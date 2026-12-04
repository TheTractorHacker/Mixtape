package com.opentune.data

import android.util.Log
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * One OkHttp client for the whole app.
 *
 * This matters: googlevideo binds a stream URL to the connection context of
 * the `player` request that minted it. If Innertube and ExoPlayer used
 * separate HTTP stacks they could resolve to different addresses (v4 vs v6)
 * and the media fetch would come back 403. Sharing the client keeps DNS,
 * address family and connection pooling identical for both.
 *
 * That sharing has a cost the defaults don't budget for. Every request the
 * app makes — [Innertube]'s player/browse calls, NewPipe's own signature and
 * `next`-endpoint fetches, [ChunkedDataSource][com.opentune.playback.ChunkedDataSource]
 * and [AudioCache][com.opentune.playback.AudioCache]'s multi-megabyte
 * chunk downloads, and every [StreamResolver] probe — funnels through this
 * one client, and OkHttp's stock [Dispatcher] allows only 5 requests in
 * flight to a single host at a time. A track streaming while its successor
 * pre-caches is two or three of those requests already; a resolve running
 * alongside them queues behind whichever is occupying the rest — invisibly,
 * since a request stuck in OkHttp's queue and a slow server both just look
 * like a request that took several extra seconds. Sized well past anything
 * this app actually drives concurrently, so the queue is never the reason a
 * request was slow.
 */
object Http {

    // ---- Temporary data-usage instrumentation --------------------------
    //
    // Added to answer, with real numbers instead of code-reading, which of
    // this app's network callers actually account for the reported data
    // usage (issue #48): every request funnels through this one client, so
    // a network interceptor here sees every byte the app receives,
    // regardless of which subsystem asked for it. Categorised by host —
    // googlevideo.com is YouTube's own audio bytes (and StreamResolver's
    // probes, distinguishable by their small actual read against a 2MB
    // Range ask), a canvas provider's CDN is motion artwork, youtube.com /
    // youtubei is API/extraction traffic. Grep logcat for "BCDataUsage"
    // during a play session; each line is one response with its actual
    // transferred bytes and the running total for its host.
    //
    // Left in place rather than deleted — the investigation this served is
    // not the last one this app will need — but off by default: flip to
    // true only while actively measuring. Wrapping every response body in a
    // counting source and writing a log line per request is not free, and
    // paying that on every install for a question already answered is the
    // wrong trade.
    private const val USAGE_LOGGING_ENABLED = false
    private const val USAGE_TAG = "BCDataUsage"
    private val usageTotals = ConcurrentHashMap<String, AtomicLong>()

    private class CountingSource(source: Source, private val onClose: (Long) -> Unit) :
        ForwardingSource(source) {
        private var bytes = 0L
        override fun read(sink: Buffer, byteCount: Long): Long {
            val read = super.read(sink, byteCount)
            if (read > 0) bytes += read
            return read
        }
        override fun close() {
            super.close()
            onClose(bytes)
        }
    }

    private class CountedBody(
        private val delegate: ResponseBody,
        private val counted: BufferedSource,
    ) : ResponseBody() {
        override fun contentType() = delegate.contentType()
        override fun contentLength() = delegate.contentLength()
        override fun source() = counted
    }

    private val usageInterceptor = okhttp3.Interceptor { chain ->
        val request = chain.request()
        val response = chain.proceed(request)
        val body = response.body
        if (body == null) {
            response
        } else {
            val host = request.url.host
            val range = request.header("Range")
            val counting = CountingSource(body.source()) { bytes ->
                val total = usageTotals.computeIfAbsent(host) { AtomicLong() }.addAndGet(bytes)
                Log.d(
                    USAGE_TAG,
                    "$host ${request.method} ${request.url.encodedPath} " +
                        "range=$range status=${response.code} bytes=$bytes total[$host]=$total",
                )
            }.buffer()
            response.newBuilder().body(CountedBody(body, counting)).build()
        }
    }
    // ---- End temporary instrumentation ----------------------------------

    /**
     * Wikimedia (artist signatures, some artist photos) answers 403 to a
     * generic client: its policy asks every client to name itself and say
     * where to reach whoever runs it. Only its hosts are given this name; every
     * other request keeps the headers its caller set, YouTube's above all.
     */
    private val WIKIMEDIA_AGENT = "Mixtape (https://github.com/justshivv/opentune) okhttp/${okhttp3.OkHttp.VERSION}"
    private val namedForWikimedia = okhttp3.Interceptor { chain ->
        val request = chain.request()
        val host = request.url.host
        val wikimedia = host == "wikimedia.org" || host.endsWith(".wikimedia.org") || host.endsWith(".wikipedia.org")
        if (wikimedia && request.header("User-Agent") == null) {
            chain.proceed(request.newBuilder().header("User-Agent", WIKIMEDIA_AGENT).build())
        } else {
            chain.proceed(request)
        }
    }

    /**
     * The one rule that holds whatever else is in the app: it talks only to the
     * servers you set up yourself (your Music Assistant server, and a Subsonic
     * server if you add one). A request to any other host fails before a
     * connection is made, so not even a DNS lookup is sent. Redirects are
     * followed here, one hop at a time, so a redirect to another host is
     * refused too (OkHttp's own following would connect before any check).
     */
    /** The hosts requests may go to; set at start-up by whoever knows the user's servers. Empty means none. */
    @Volatile var allowedHosts: () -> Set<String> = { emptySet() }

    private val yourServersOnly = okhttp3.Interceptor { chain ->
        // Casting talks to a speaker or TV on the local network: a request marked for that may go to a private address.
        val lan = chain.request().header(LAN_HEADER) != null
        val lanHost = chain.request().url.host
        // A feature the user starts and agreed to (naming a song) may reach its one service, that host only.
        val onRequest = chain.request().header(ALLOW_HEADER)?.takeIf { it in REQUEST_HOSTS }
        fun check(url: okhttp3.HttpUrl) {
            val ok = url.host in allowedHosts() || (lan && url.host == lanHost && isPrivateAddress(url.host)) || (onRequest != null && url.host == onRequest)
            if (!ok) throw java.io.IOException("Blocked: ${url.host} isn't one of your servers")
        }
        var request = chain.request().newBuilder().removeHeader(LAN_HEADER).removeHeader(ALLOW_HEADER).build()
        var hops = 0
        while (true) {
            check(request.url)
            val response = chain.proceed(request)
            val location = response.header("Location")
            if (response.code !in REDIRECTS || location == null) return@Interceptor response
            val next = response.request.url.resolve(location) ?: return@Interceptor response
            if (++hops > 10) { response.close(); throw java.io.IOException("Too many redirects") }
            response.close()
            val keepBody = response.code == 307 || response.code == 308
            // Never move from https to http, and never carry credentials to a different origin.
            if (request.url.isHttps && !next.isHttps) throw java.io.IOException("Blocked: redirect from https to http")
            val sameOrigin = next.scheme == request.url.scheme && next.host == request.url.host && next.port == request.url.port
            request = request.newBuilder().url(next).apply {
                if (!keepBody) method("GET", null)
                if (!sameOrigin) { removeHeader("Authorization"); removeHeader("Cookie"); removeHeader("Proxy-Authorization") }
            }.build()
        }
        @Suppress("UNREACHABLE_CODE") throw IllegalStateException()
    }
    private val REDIRECTS = setOf(301, 302, 303, 307, 308)

    /** Marks a request to a device on the local network (see [yourServersOnly]); removed before it is sent. */
    const val LAN_HEADER = "X-Mixtape-Lan"

    /** Names the one outside host a request may reach, if it is on [REQUEST_HOSTS]; removed before it is sent. */
    const val ALLOW_HEADER = "X-Mixtape-Allow"

    /** The only outside services any feature may ask for, each only when the user has agreed to it. */
    val REQUEST_HOSTS = setOf("amp.shazam.com")

    /**
     * A private-network IP literal, for casting to a speaker or TV on the local network. Names never count
     * (they could point anywhere), and neither do loopback (the phone itself) or link-local addresses
     * (cloud metadata lives there): only 10/8, 172.16/12, 192.168/16 and IPv6 unique-local fc00::/7.
     */
    internal fun isPrivateAddress(host: String): Boolean {
        val v4 = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})""").matchEntire(host)
        if (v4 != null) {
            val parts = v4.groupValues.drop(1).map { it.toInt() }
            if (parts.any { it > 255 }) return false
            val (a, b) = parts[0] to parts[1]
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
        }
        // Only a real IPv6 literal (hex groups and colons) is looked at; "fd.example.com" is a name.
        val h = host.trim('[', ']').lowercase()
        if (':' !in h || !Regex("[0-9a-f:]+").matches(h)) return false
        val first = h.substringBefore(':').toIntOrNull(16) ?: return false
        return (first and 0xFE00) == 0xFC00
    }

    /** For the connect check only: the address being tried isn't saved, so it can't be on the list yet. */
    val connectClient: OkHttpClient by lazy { client.newBuilder().apply { interceptors().remove(yourServersOnly) }.followRedirects(true).followSslRedirects(true).build() }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 16 })
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .addInterceptor(namedForWikimedia)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(yourServersOnly)
        .apply { if (USAGE_LOGGING_ENABLED) addNetworkInterceptor(usageInterceptor) }
        .build()
}
