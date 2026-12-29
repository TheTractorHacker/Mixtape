package com.opentune.data.ma

import android.content.Context
import com.opentune.data.DebugLog as Log
import com.opentune.data.Http
import com.opentune.data.model.BrowseItem
import com.opentune.data.model.BrowseType
import com.opentune.data.model.HomeShelf
import com.opentune.data.model.ShelfItem
import com.opentune.data.model.Song
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Your Music Assistant server, the app's only music source.
 *
 * Talks to MA's HTTP command API (`POST /api` with a bearer token), which
 * mirrors the WebSocket commands. Songs are [Song]s whose id is [PREFIX] plus
 * the MA item URI (`ma:library://track/12`). Albums, artists and playlists are
 * browse ids built the same way. Covers are stored as `ma://image/<proxy_id>`,
 * carrying no host or token, and turned into a real `/imageproxy` URL only when
 * an image is loaded ([resolveCover]).
 *
 * The long-lived token is kept in the Android Keystore ([SecureStore]) and is
 * never written to any log.
 */
object MusicAssistant {
    const val PREFIX = "ma:"
    private const val COVER_PREFIX = "ma://image/"
    private const val TAG = "MusicAssistant"
    private const val K_URL = "url"
    private const val K_ALT = "url_alt"
    // The addresses last connected to, kept through Disconnect (they aren't secret) so signing in again starts from them.
    private const val K_LAST_URL = "last_url"
    private const val K_LAST_ALT = "last_url_alt"
    private const val K_TOKEN = "token"
    private const val K_SERVER_ID = "server_id"
    private const val K_CLIENT = "client_id"

    /** [url] is the address in use; [alternate] is the other one (e.g. the VPN address when away from home), tried when [url] stops answering. */
    data class Server(val url: String, val token: String, val serverId: String?, val name: String?, val alternate: String? = null)

    private val json = Json { ignoreUnknownKeys = true }
    private var store: SecureStore? = null
    private val _server = MutableStateFlow<Server?>(null)
    val server: StateFlow<Server?> = _server.asStateFlow()

    fun init(context: Context) {
        val s = SecureStore(context)
        store = s
        val url = s.get(K_URL)
        val token = s.get(K_TOKEN)
        if (url != null && token != null) _server.value = Server(url, token, s.get(K_SERVER_ID), null, s.get(K_ALT))
        reselectSoon()
    }

    /** The saved second address, for the connect dialog. */
    fun savedAlternate(): String? = store?.get(K_ALT)

    /** The address in use, else the one last connected to (it outlives Disconnect), to prefill sign-in. */
    fun lastAddress(): String? = _server.value?.url ?: store?.get(K_LAST_URL)

    /** The second address in use, else the one last saved with [lastAddress]. */
    fun lastAlternate(): String? = _server.value?.alternate ?: store?.get(K_ALT) ?: store?.get(K_LAST_ALT)

    private val reselectScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private var reselectJob: kotlinx.coroutines.Job? = null

    /** Called when the network changes: re-checks which address answers. */
    fun reselectSoon() {
        // Another network can have another machine at the same address.
        forgetCheckedAddresses()
        if (_server.value?.alternate == null) return
        reselectJob?.cancel()
        reselectJob = reselectScope.launch { kotlinx.coroutines.delay(1000); reselect() }
    }

    private val probe: okhttp3.OkHttpClient by lazy {
        Http.connectClient.newBuilder().connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS).callTimeout(3, java.util.concurrent.TimeUnit.SECONDS).build()
    }

    /** The server_id [base] reports, or null if it doesn't answer as a Music Assistant server. */
    private fun idAt(base: String): String? = runCatching {
        probe.newCall(Request.Builder().url("$base/info").build()).execute().use { r ->
            if (!r.isSuccessful) null else json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject["server_id"].string()
        }
    }.getOrNull()

    /** How long a plain-http address is taken to still be the server it last proved to be (the desktop hears of no network changes). */
    private const val CHECKED_MS = 60_000L
    private val checked = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Counts the times the results were dropped, so a check that was under way across a network change isn't kept. */
    private var checkRound = 0

    internal fun forgetCheckedAddresses() = synchronized(checked) { checkRound++; checked.clear() }

    /**
     * Call before the saved token goes to [base]. Over plain http nothing else says who is there: on another network
     * the same address can be some other machine, so its `/info` must name the saved server first. Https proves itself
     * with its certificate. `server_id` is no secret, so this stops the token going to a stranger by accident, not to
     * someone set on getting it.
     *
     * [fresh] asks again even if it was checked a moment ago: for a new socket, which is rare enough to afford it.
     */
    internal fun requireSameServer(base: String, fresh: Boolean = false) {
        val s = _server.value ?: return
        if ((base != s.url && base != s.alternate) || !base.startsWith("http://")) return
        // Nothing saved to compare with (a sign-in from a very old version): nothing is sent.
        val id = s.serverId ?: throw IOException("Can't confirm this is your server: sign in again")
        val now = System.nanoTime() / 1_000_000
        if (!fresh && checked[base]?.let { now - it < CHECKED_MS } == true) return
        // An earlier pass no longer counts, however this check ends; nor does one still under way elsewhere.
        val round = synchronized(checked) { checked.remove(base); ++checkRound }
        // Failures to connect come through as they are, so the other address is still tried.
        val found = Http.connectClient.newCall(Request.Builder().url("$base/info").build()).execute().use { r ->
            runCatching { json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject["server_id"].string() }.getOrNull()
        }
        if (found != id) throw IOException("Something other than your server answered at its address, so your sign-in wasn't sent")
        synchronized(checked) { if (round == checkRound) checked[base] = now }
    }

    /** True only if [base] answers and is the very server [serverId] names; an unknown id never matches. */
    private fun answers(base: String, serverId: String?): Boolean = serverId != null && idAt(base) == serverId

    /** Switches between the two saved addresses to whichever one answers; the one in use is kept if it does. */
    suspend fun reselect() = withContext(Dispatchers.IO) {
        val s = _server.value ?: return@withContext
        val other = s.alternate ?: return@withContext
        if (answers(s.url, s.serverId)) return@withContext
        // Never trade an encrypted address for a plain one: the token would travel unencrypted.
        if (s.url.startsWith("https://") && other.startsWith("http://")) return@withContext
        if (answers(other, s.serverId)) {
            _server.compareAndSet(s, s.copy(url = other, alternate = s.url))
            MaPlayback.warmUp()
        }
    }

    /** Run after a server connects (the phone syncs its likes); the desktop app doesn't need it. */
    @Volatile var onConnected: (() -> Unit)? = null

    private val memoryClientIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** A stable id for this install as a Music Assistant player, so the server keeps one player entry for it. */
    fun clientId(role: String = "player"): String {
        val s = store ?: return memoryClientIds.getOrPut(role) { java.util.UUID.randomUUID().toString() }
        val key = if (role == "player") K_CLIENT else "${K_CLIENT}_$role"
        s.get(key)?.let { return it }
        return java.util.UUID.randomUUID().toString().also { s.put(key, it) }
    }

    // ---- Ids ----------------------------------------------------------------------

    fun isMa(id: String?) = id?.startsWith(PREFIX) == true

    /** `library://track/12` for `ma:library://track/12`. */
    fun uriOf(id: String): String = id.removePrefix(PREFIX)

    /** A parsed MA item URI: provider (instance or domain), media type and item id. */
    data class Uri(val provider: String, val type: String, val itemId: String) {
        override fun toString() = "$provider://$type/$itemId"
    }

    fun parseUri(idOrUri: String): Uri? {
        val u = idOrUri.removePrefix(PREFIX)
        val scheme = u.indexOf("://")
        if (scheme <= 0) return null
        val rest = u.substring(scheme + 3)
        val slash = rest.indexOf('/')
        if (slash <= 0 || slash == rest.length - 1) return null
        return Uri(u.substring(0, scheme), rest.substring(0, slash), rest.substring(slash + 1))
    }

    fun browseType(browseId: String): BrowseType = when (parseUri(browseId)?.type) {
        "album" -> BrowseType.ALBUM
        "artist" -> BrowseType.ARTIST
        "playlist" -> BrowseType.PLAYLIST
        else -> BrowseType.OTHER
    }

    // ---- Connecting ---------------------------------------------------------------

    /**
     * Checks that [address] is a Music Assistant server (`GET /info`), that the
     * token is accepted, and remembers both. Without a scheme only https is tried;
     * type `http://` to use a plain-http server (the token then travels unencrypted).
     * The token is only sent to a server whose `/info` identifies as MA. The saved token is only sent to the
     * saved server (same `server_id`), and not over http when it was in use over https; the second address only
     * gets a token after its `server_id` matches.
     */
    suspend fun connect(address: String, token: String, alternate: String = ""): Result<Server> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = token.trim()
            require(clean.isNotEmpty()) { "Paste the long-lived token from Music Assistant" }
            val candidates = baseUrls(address)
            if (candidates.isEmpty()) throw BadAddressException()
            var last: Throwable? = null
            // Never fall back from an encrypted address to a plain one: the token would travel unencrypted.
            val second = baseUrls(alternate).firstOrNull()?.takeUnless { candidates.first().startsWith("https://") && it.startsWith("http://") }
            // Away from home the first address may not answer: the second one is then tried first.
            val primary = candidates.first()
            val saved = _server.value
            val keeping = saved != null && clean == saved.token
            val primaryId = if (second != null && second != primary) idAt(primary) else null
            // Which server the second address must be: the one the first reports, else the saved one when these are its addresses.
            val expected = primaryId ?: saved?.serverId?.takeIf { primary == saved.url || primary == saved.alternate }
            val order = if (second != null && second != primary && primaryId == null) listOf(second, primary)
            else listOf(primary) + listOfNotNull(second?.takeIf { it != primary })
            val failures = mutableListOf<String>()
            val tried = mutableListOf<Throwable>()
            for (base in order) {
                val other = if (base == primary) second?.takeIf { it != primary } else primary
                val attempt = runCatching {
                    val obj = infoAt(base)
                    if (obj["server_id"].string() == null || obj["schema_version"].int() == null) throw NotMusicAssistantException()
                    val id = obj["server_id"].string()
                    if (keeping && id != saved?.serverId) throw IOException("A different server from the saved one: sign in or paste its token")
                    if (keeping && saved?.url?.startsWith("https://") == true && base.startsWith("http://")) {
                        throw IOException("The saved token isn't sent over http: sign in or paste a token")
                    }
                    // Fails closed: with nothing to compare against, the second address gets no token.
                    if (base != primary && expected == null) throw IOException("Can't confirm this is the same server: put the address that works now first")
                    if (base != primary && id != expected) throw IOException("The two addresses are different servers")
                    // The token is only checked after the server proved to be MA.
                    call(base, clean, "music/tracks/library_items", buildJsonObject { put("limit", 1) })
                    // The second address can't be reached from wherever the phone is right now, but if it answers it
                    // has to be this same server. It's only used later after /info proves that again.
                    if (other != null) {
                        val otherId = idAt(other)
                        if (otherId != null && otherId != obj["server_id"].string()) throw IOException("The two addresses are different servers")
                    }
                    Server(base, clean, obj["server_id"].string(), obj["name"].string(), other)
                }
                attempt.onSuccess { s ->
                    store?.put(K_URL, s.url); store?.put(K_TOKEN, s.token); store?.put(K_SERVER_ID, s.serverId); store?.put(K_ALT, s.alternate)
                    store?.put(K_LAST_URL, s.url); store?.put(K_LAST_ALT, s.alternate)
                    _server.value = s
                    MaPlayback.warmUp()
                    onConnected?.invoke()
                    return@runCatching s
                }
                attempt.exceptionOrNull()?.let { tried += it }
                last = attempt.exceptionOrNull()
                failures += "$base: ${last?.message?.substringBefore(" from /")?.take(120)}"
            }
            // With two addresses, say what went wrong with each one; each failure stays attached, so it can be explained.
            throw if (failures.size > 1) IOException(failures.joinToString("\n")).also { e -> tried.forEach(e::addSuppressed) }
            else last ?: IOException("Couldn't reach the server")
        }
    }

    /** Signs in with a Music Assistant username and password instead of a pasted token. */
    suspend fun signIn(address: String, username: String, password: String, alternate: String = ""): Result<Server> =
        obtainToken(address, alternate, "That user name or password wasn't accepted") { base ->
            require(username.isNotBlank() && password.isNotEmpty()) { "Enter your Music Assistant user name and password" }
            call(base, "", "auth/login", buildJsonObject { put("username", username.trim()); put("password", password); put("provider_id", "builtin"); put("device_name", "Mixtape") }, strict = true)
        }

    /** Signs in with a one-time join code made in Music Assistant. */
    suspend fun signInWithCode(address: String, code: String, alternate: String = ""): Result<Server> =
        obtainToken(address, alternate, "That code wasn't accepted") { base ->
            require(code.isNotBlank()) { "Enter the join code" }
            call(base, "", "auth/join_code/exchange", buildJsonObject { put("code", code.trim()) }, strict = true)
        }

    /**
     * Asks a server that proved to be Music Assistant (`/info`, as in [connect]) for a token with [login], which is called
     * with no token, then swaps it for a long-lived one and connects with that. Credentials only go to such a server, and
     * never from an https address to an http one.
     */
    private suspend fun obtainToken(address: String, alternate: String, refused: String, login: (String) -> JsonElement): Result<Server> = withContext(Dispatchers.IO) {
        runCatching {
            val primary = baseUrls(address).firstOrNull() ?: throw BadAddressException()
            // A password or code goes to the address typed in the first box and nowhere else: there is no saved
            // server to prove a second address is the same one. (The token it yields is then checked against both.)
            val order = listOf(primary)
            val failures = mutableListOf<String>()
            var last: Throwable? = null
            for (base in order) {
                val attempt = runCatching {
                    val obj = infoAt(base)
                    if (obj["server_id"].string() == null || obj["schema_version"].int() == null) throw NotMusicAssistantException()
                    // A 401 or 403 here is the server turning down the password or code, not a token.
                    val result = try { login(base).obj() } catch (e: MaRefusedException) { throw MaRefusedException(refused) }
                    if (result["success"].bool() == false) throw MaRefusedException(result["error"].string()?.takeIf { it.isNotBlank() } ?: refused)
                    val access = result["access_token"].string() ?: throw MaRefusedException(refused)
                    // A login token renews itself while used; a long-lived one lasts a year whatever happens.
                    runCatching { call(base, access, "auth/token/create", buildJsonObject { put("name", "Mixtape") }, strict = true).string() }.getOrNull()?.takeIf { it.isNotBlank() } ?: access
                }
                attempt.onSuccess { token -> return@runCatching connect(address, token, alternate).getOrThrow() }
                last = attempt.exceptionOrNull()
                failures += "$base: ${last?.message?.substringBefore(" from /")?.take(120)}"
            }
            throw last ?: IOException("Couldn't reach the server")
        }
    }

    fun disconnect() {
        forgetCheckedAddresses()
        store?.put(K_URL, null); store?.put(K_TOKEN, null); store?.put(K_SERVER_ID, null); store?.put(K_ALT, null)
        _server.value = null
    }

    // ---- Library ------------------------------------------------------------------

    suspend fun tracks(favorite: Boolean = false, search: String? = null, limit: Int = 100, offset: Int = 0, orderBy: String = "name"): List<Song> =
        items("music/tracks/library_items", favorite, search, limit, offset, orderBy).map(::song)

    /** A shuffled pick from the library: what plays on after a song when nothing else is queued. */
    suspend fun randomTracks(limit: Int = 25): List<Song> = tracks(limit = limit, orderBy = "random")

    /** A track's length, which the WAV header for its stream needs. */
    suspend fun durationMs(songId: String): Long {
        val u = parseUri(songId) ?: throw IOException("Bad track id")
        val track = call("music/tracks/get_track", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).obj()
        return ((track["duration"].double() ?: 0.0) * 1000).toLong()
    }

    /** What a track is stored as on the server: codec (FLAC, MP3…), bit depth, sample rate in Hz, bitrate in kbps. */
    data class AudioInfo(val codec: String, val bits: Int?, val sampleRate: Int?, val kbps: Int?)

    suspend fun audioInfo(songId: String): AudioInfo? = runCatching {
        val u = parseUri(songId) ?: return null
        val track = call("music/tracks/get_track", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).obj()
        val mappings = track["provider_mappings"].list().map { it.obj() }
        val best = mappings.firstOrNull { it["available"].bool() != false && it["audio_format"] != null } ?: return null
        val f = best["audio_format"].obj()
        val codec = (f["content_type"].string() ?: f["codec_type"].string())?.takeIf { it.isNotBlank() && it != "?" } ?: return null
        AudioInfo(codec.uppercase(), f["bit_depth"].int()?.takeIf { it > 0 }, f["sample_rate"].int()?.takeIf { it > 0 }, f["bit_rate"].int()?.takeIf { it > 0 })
    }.getOrNull()

    suspend fun albums(favorite: Boolean = false, search: String? = null, limit: Int = 100, offset: Int = 0, orderBy: String = "name"): List<BrowseItem> =
        items("music/albums/library_items", favorite, search, limit, offset, orderBy).map { browse(it, BrowseType.ALBUM) }

    suspend fun artists(favorite: Boolean = false, search: String? = null, limit: Int = 100, offset: Int = 0, orderBy: String = "name"): List<BrowseItem> =
        fillArtistCovers(items("music/artists/library_items", favorite, search, limit, offset, orderBy).map { browse(it, BrowseType.ARTIST) })

    suspend fun playlists(favorite: Boolean = false, search: String? = null, limit: Int = 100, offset: Int = 0, orderBy: String = "name"): List<BrowseItem> =
        items("music/playlists/library_items", favorite, search, limit, offset, orderBy).map { browse(it, BrowseType.PLAYLIST) }

    /** What a full A to Z list of the library holds. */
    enum class LibraryKind(internal val api: String) { SONGS("tracks"), ALBUMS("albums"), ARTISTS("artists") }

    /**
     * One line of a full library list: a song for [LibraryKind.SONGS], else an album or artist, with
     * the name and the sort name the server may order the list by (letter jumping needs to know which).
     */
    data class LibraryEntry(val name: String, val sortName: String?, val song: Song? = null, val item: BrowseItem? = null)

    /** [limit] of the library's songs, albums or artists from [offset], A to Z, optionally only those matching [search]. */
    suspend fun libraryPage(kind: LibraryKind, search: String?, limit: Int, offset: Int): List<LibraryEntry> =
        items("music/${kind.api}/library_items", false, search, limit, offset, "name").map { e ->
            val o = e.obj()
            val name = o["name"].string().orEmpty()
            val sortName = o["sort_name"].string()
            when (kind) {
                LibraryKind.SONGS -> LibraryEntry(name, sortName, song = song(e))
                LibraryKind.ALBUMS -> LibraryEntry(name, sortName, item = browse(e, BrowseType.ALBUM))
                LibraryKind.ARTISTS -> LibraryEntry(name, sortName, item = browse(e, BrowseType.ARTIST))
            }
        }

    /** How many songs, albums or artists the library holds, or null when the server can't say. */
    suspend fun libraryCount(kind: LibraryKind): Int? = try {
        call("music/${kind.api}/count", buildJsonObject {}).int()?.takeIf { it in 0..1_000_000 }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "count failed", e)
        null
    }

    /** [items] with a cover borrowed from an album for each artist the server has no picture of (a few at a time). */
    suspend fun withArtistCovers(items: List<BrowseItem>): List<BrowseItem> = fillArtistCovers(items)

    /**
     * The names of the music genres that have something in the library. Servers without genres refuse the command.
     * Without `hide_empty` the server also lists its whole built-in catalogue, podcast and audiobook genres included.
     */
    suspend fun genres(limit: Int = 100): List<String> =
        call("music/genres/library_items", buildJsonObject {
            put("limit", limit); put("offset", 0); put("order_by", "name")
            put("hide_empty", true); put("content_type", "music")
        }).list().mapNotNull { it.obj()["name"].string() }

    suspend fun albumTracks(browseId: String): List<Song> = withUri(browseId) { u ->
        call("music/albums/album_tracks", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).list().map(::song)
    }

    suspend fun playlistTracks(browseId: String): List<Song> = withUri(browseId) { u ->
        val all = ArrayList<Song>()
        var page = 0
        while (page < MAX_PAGES) {
            val chunk = call("music/playlists/playlist_tracks", buildJsonObject {
                put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider); put("page", page)
            }).list().map(::song)
            if (chunk.isEmpty()) break
            all += chunk
            page++
        }
        all.distinctBy { it.videoId }
    }

    suspend fun artistAlbums(browseId: String): List<BrowseItem> = withUri(browseId) { u ->
        call("music/artists/artist_albums", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).list().map { browse(it, BrowseType.ALBUM) }
    }

    suspend fun artistTracks(browseId: String): List<Song> = withUri(browseId) { u ->
        call("music/artists/artist_tracks", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).list().map(::song)
    }

    /** An album, artist or playlist by id, for its title and cover. */
    suspend fun item(browseId: String): BrowseItem = withUri(browseId) { u ->
        val type = when (u.type) { "album" -> BrowseType.ALBUM; "artist" -> BrowseType.ARTIST; "playlist" -> BrowseType.PLAYLIST; else -> BrowseType.OTHER }
        val command = "music/${u.type}s/get_${u.type}"
        browse(call(command, buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).obj(), type)
    }

    data class Results(val songs: List<Song>, val albums: List<BrowseItem>, val artists: List<BrowseItem>, val playlists: List<BrowseItem>)

    /**
     * [search], and when nothing it found looks like what was typed, once more with the spelling your library
     * uses ("downtwn" finds "Downtown"). The corrected results come first.
     */
    suspend fun searchForgiving(query: String, limit: Int = 25): Results {
        val first = search(query, limit)
        val typed = SearchSpell.normalize(query)
        if (typed.length < 4) return first
        val found = first.songs.any { typed in SearchSpell.normalize(it.title + " " + it.artist) } ||
            first.albums.any { typed in SearchSpell.normalize(it.title + " " + it.subtitle) } ||
            first.artists.any { typed in SearchSpell.normalize(it.title) } ||
            first.playlists.any { typed in SearchSpell.normalize(it.title) }
        if (found) return first
        val fixed = runCatching { SearchSpell.correct(query, vocabulary()) }.getOrNull()?.takeIf { it != typed } ?: return first
        val second = runCatching { search(fixed, limit) }.getOrNull() ?: return first
        return Results(
            (second.songs + first.songs).distinctBy { it.videoId },
            (second.albums + first.albums).distinctBy { it.browseId },
            (second.artists + first.artists).distinctBy { it.browseId },
            (second.playlists + first.playlists).distinctBy { it.browseId },
        )
    }

    private var vocabulary: Triple<String, Long, SearchSpell.Vocabulary>? = null

    /** The names of your artists, albums and playlists, kept for ten minutes. */
    private suspend fun vocabulary(): SearchSpell.Vocabulary {
        val server = _server.value?.url.orEmpty()
        vocabulary?.let { (url, at, v) -> if (url == server && System.currentTimeMillis() - at < 10 * 60_000L) return v }
        val names = ArrayList<String>()
        for (command in listOf("music/artists/library_items", "music/albums/library_items", "music/playlists/library_items")) {
            names += items(command, false, null, 5000, 0, "name").mapNotNull { it.obj()["name"].string() }
        }
        return SearchSpell.Vocabulary(names).also { vocabulary = Triple(server, System.currentTimeMillis(), it) }
    }

    /** Artists Music Assistant has no picture of borrow the cover of one of their albums. */
    private val artistCovers = java.util.concurrent.ConcurrentHashMap<String, String>()

    private suspend fun artistCover(uri: String): String? {
        artistCovers[uri]?.let { return it.ifEmpty { null } }
        val u = parseUri(uri) ?: return null
        val albums = runCatching {
            call("music/artists/artist_albums", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).list()
        }.getOrNull() ?: return null
        val cover = albums.firstNotNullOfOrNull { imageId(it.obj()) }?.let(::coverRef)
        artistCovers[uri] = cover.orEmpty()
        return cover
    }

    private suspend fun fillArtistCovers(items: List<BrowseItem>): List<BrowseItem> {
        val missing = items.filter { it.type == BrowseType.ARTIST && it.thumbnailUrl == null }.take(MAX_ARTIST_FILL)
        if (missing.isEmpty()) return items
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        val covers = kotlinx.coroutines.coroutineScope {
            missing.map { item -> async { gate.withPermit { item.browseId to artistCover(item.browseId) } } }.awaitAll().toMap()
        }
        return items.map { item -> covers[item.browseId]?.let { item.copy(thumbnailUrl = it) } ?: item }
    }

    private suspend fun fillShelfArtists(shelves: List<HomeShelf>): List<HomeShelf> {
        val artists = shelves.flatMap { it.items }.filter { it.thumbnailUrl == null && it.browseId?.let { id -> parseUri(id)?.type } == "artist" }.take(MAX_ARTIST_FILL)
        if (artists.isEmpty()) return shelves
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        val covers = kotlinx.coroutines.coroutineScope {
            artists.map { item -> async { gate.withPermit { item.browseId!! to artistCover(item.browseId!!) } } }.awaitAll().toMap()
        }
        return shelves.map { shelf -> shelf.copy(items = shelf.items.map { item -> item.browseId?.let { covers[it] }?.let { item.copy(thumbnailUrl = it) } ?: item }) }
    }

    suspend fun search(query: String, limit: Int = 25): Results {
        val r = call("music/search", buildJsonObject {
            put("search_query", query)
            put("media_types", JsonArray(listOf("track", "album", "artist", "playlist").map(::JsonPrimitive)))
            put("limit", limit)
        }).obj()
        return Results(
            r["tracks"].list().map(::song),
            r["albums"].list().map { browse(it, BrowseType.ALBUM) },
            fillArtistCovers(r["artists"].list().map { browse(it, BrowseType.ARTIST) }),
            r["playlists"].list().map { browse(it, BrowseType.PLAYLIST) },
        )
    }

    suspend fun recentlyPlayed(limit: Int = 30): List<Song> =
        call("music/recently_played_items", buildJsonObject { put("limit", limit) }).list().filter { it.obj()["media_type"].string() == "track" }.map(::song)

    suspend fun recentlyAdded(limit: Int = 30): List<Song> =
        call("music/recently_added_tracks", buildJsonObject { put("limit", limit) }).list().map(::song)

    /** MA's own home feed: its recommendation folders become shelves. */
    suspend fun home(): List<HomeShelf> =
        fillShelfArtists(shelvesFrom(call("music/recommendations", buildJsonObject {})))

    // ---- Likes and history -------------------------------------------------------------

    suspend fun setFavorite(songId: String, favorite: Boolean) {
        val u = parseUri(songId) ?: return
        if (favorite) call("music/favorites/add_item", buildJsonObject { put("item", u.toString()) })
        else {
            val libraryId = libraryItemId(u) ?: return
            call("music/favorites/remove_item", buildJsonObject { put("media_type", u.type); put("library_item_id", libraryId) })
        }
    }

    /** A provider item's id in MA's own library, which favorites are keyed by. */
    private suspend fun libraryItemId(u: Uri): String? {
        if (u.provider == "library") return u.itemId
        val track = call("music/tracks/get_track", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).obj()
        return track["item_id"].string()?.takeIf { track["provider"].string() == "library" }
    }

    private fun mapping(u: Uri): JsonObject = buildJsonObject {
        put("item_id", u.itemId); put("provider", u.provider); put("media_type", u.type); put("name", ""); put("uri", u.toString())
    }

    suspend fun markPlayed(songId: String, seconds: Int, fullyPlayed: Boolean) {
        val u = parseUri(songId) ?: return
        runCatching {
            call("music/mark_played", buildJsonObject {
                put("media_item", mapping(u)); put("fully_played", fullyPlayed); put("seconds_played", seconds); put("user_initiated", true)
            })
        }.onFailure { Log.w(TAG, "mark_played failed", it) }
    }

    /** One row of the server's play history: a track, when it was played (ms) and how much of it was heard. */
    data class ServerPlay(val id: String, val title: String, val artist: String, val playedAt: Long, val seconds: Int, val fullyPlayed: Boolean)

    /**
     * The signed-in user's plays, newest first, from the server's dated play history (the patched `music/play_history`),
     * or null when the server has no such command or can't be reached. Rows for albums and artists are left out.
     */
    suspend fun playHistory(limit: Int = 200, offset: Int = 0, afterMs: Long? = null): List<ServerPlay>? = runCatching {
        call("music/play_history", buildJsonObject {
            put("media_type", "track"); put("limit", limit); put("offset", offset)
            afterMs?.let { put("after", it / 1000) }
        }).list().mapNotNull(::playOf)
    }.onFailure { Log.w(TAG, "play_history failed", it) }.getOrNull()

    internal fun playOf(e: JsonElement): ServerPlay? {
        val o = e.obj()
        if (o["media_type"].string().let { it != null && it != "track" }) return null
        val uri = o["uri"].string()
            ?: run { val p = o["provider"].string(); val id = o["item_id"].string(); if (p == null || id == null) return null else "$p://track/$id" }
        val title = o["name"].string()?.takeIf { it.isNotBlank() } ?: return null
        val artists = o["artists"].list().mapNotNull { it.string() ?: it.obj()["name"].string() }
        val ts = o["timestamp"].double() ?: return null
        return ServerPlay(
            PREFIX + uri, title, artists.joinToString(", "), (ts * 1000).toLong(),
            o["seconds_played"].double()?.toInt() ?: 0,
            o["fully_played"].let { it.bool() ?: (it.double() ?: 0.0) != 0.0 },
        )
    }

    /** The song for a Music Assistant track id, with its cover and length, or null. */
    suspend fun songFor(songId: String): Song? = runCatching {
        val u = parseUri(songId) ?: return null
        song(call("music/tracks/get_track", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }))
    }.getOrNull()

    /**
     * Sends dated plays to the server's play history: (song id, played at in ms, seconds heard). The server skips ones
     * it already has, so sending the same plays again is safe. Returns (added, skipped), or null if the server can't.
     */
    suspend fun importPlayEvents(events: List<Triple<String, Long, Int>>): Pair<Int, Int>? {
        var added = 0; var skipped = 0
        for (batch in events.chunked(500)) {
            val r = runCatching {
                call("music/import_play_events", buildJsonObject {
                    put("events", JsonArray(batch.mapNotNull { (id, at, secs) ->
                        val u = parseUri(id) ?: return@mapNotNull null
                        buildJsonObject { put("uri", u.toString()); put("played_at", at / 1000); put("seconds_played", secs) }
                    }))
                }).obj()
            }.onFailure { Log.w(TAG, "import_play_events failed", it) }.getOrNull() ?: return null
            added += r["imported"].double()?.toInt() ?: 0
            skipped += r["skipped"].double()?.toInt() ?: 0
        }
        return added to skipped
    }

    /** The synced (LRC) or plain lyrics MA holds for a track, or null. */
    suspend fun lyrics(songId: String): Pair<String?, String?>? = runCatching {
        val u = parseUri(songId) ?: return null
        val track = call("music/tracks/get_track", buildJsonObject { put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider) }).obj()
        val r = call("metadata/get_track_lyrics", buildJsonObject { put("track", track) })
        val arr = (r as? JsonArray)?.map { it.string() } ?: emptyList()
        if (arr.size >= 2) arr[0] to arr[1] else if (arr.size == 1) arr[0] to null else null
    }.getOrNull()

    // ---- Covers ---------------------------------------------------------------------

    fun coverRef(proxyId: String?): String? = proxyId?.takeIf { it.isNotBlank() }?.let { "$COVER_PREFIX$it" }
    fun isCoverRef(url: String?) = url?.startsWith(COVER_PREFIX) == true

    /** The smallest size MA serves covers at that is at least [size] pixels, or the largest. */
    fun coverSize(size: Int): Int = intArrayOf(80, 160, 256, 512, 1024).firstOrNull { it >= size } ?: 1024

    /** The real `/imageproxy` URL for a [coverRef] at [size] pixels (snapped to what MA serves), or the input unchanged. */
    fun resolveCover(url: String?, size: Int = 512): String? {
        if (!isCoverRef(url)) return url
        val s = _server.value ?: return null
        val base = s.url.toHttpUrlOrNull() ?: return null
        val px = coverSize(size)
        return base.newBuilder().addPathSegment("imageproxy").addPathSegment(url!!.removePrefix(COVER_PREFIX))
            .addQueryParameter("size", px.toString()).addQueryParameter("fmt", "jpeg").build().toString()
    }

    /** The configured server's host, the only one covers are fetched from. */
    fun host(): String? = _server.value?.url?.toHttpUrlOrNull()?.host

    // ---- Requests ---------------------------------------------------------------

    private suspend fun items(command: String, favorite: Boolean, search: String?, limit: Int, offset: Int, orderBy: String): List<JsonElement> =
        call(command, buildJsonObject {
            if (favorite) put("favorite", true)
            if (!search.isNullOrBlank()) put("search", search)
            put("limit", limit); put("offset", offset); put("order_by", orderBy)
        }).list()

    private suspend fun <T> withUri(browseId: String, block: suspend (Uri) -> T): T =
        block(parseUri(browseId) ?: throw IOException("Not a Music Assistant item: $browseId"))

    /** Any Music Assistant command, for the playback code that sits next to this client. */
    suspend fun command(command: String, args: JsonObject = buildJsonObject {}): JsonElement = call(command, args)

    private suspend fun call(command: String, args: JsonObject): JsonElement = withContext(Dispatchers.IO) {
        val s = _server.value ?: throw IOException("No Music Assistant server connected")
        try {
            requireSameServer(s.url)
            call(s.url, s.token, command, args)
        } catch (e: java.net.ConnectException) {
            retryOther(s, command, args, e)
        } catch (e: java.net.SocketTimeoutException) {
            retryOther(s, command, args, e)
        } catch (e: java.net.UnknownHostException) {
            retryOther(s, command, args, e)
        }
    }

    /** The address in use didn't answer: try the other one once. */
    private suspend fun retryOther(s: Server, command: String, args: JsonObject, cause: Exception): JsonElement {
        if (s.alternate == null) throw cause
        reselect()
        val now = _server.value ?: throw cause
        if (now.url == s.url) throw cause
        requireSameServer(now.url)
        return call(now.url, now.token, command, args)
    }

    private fun client(base: String) = if (_server.value?.url == base) Http.client else Http.connectClient

    /** For sign-in: a redirect (to plain http, say) would carry the password along, so none is followed. */
    private val signInClient by lazy { Http.connectClient.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    private fun call(base: String, token: String, command: String, args: JsonObject, strict: Boolean = false): JsonElement {
        val body = buildJsonObject { put("command", command); put("args", args) }.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("$base/api").apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }.post(body).build()
        (if (strict) signInClient else client(base)).newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.isRedirect) throw IOException("The server redirected the request, which isn't followed when signing in")
            if (r.code == 401 || r.code == 403) throw MaRefusedException("Music Assistant refused the token")
            if (!r.isSuccessful) throw IOException("Music Assistant answered ${r.code}")
            return if (text.isBlank()) JsonNull else json.parseToJsonElement(text)
        }
    }

    /** `/info` as JSON; anything that isn't a JSON object (a router's login page, say) isn't Music Assistant. */
    private fun infoAt(base: String): JsonObject {
        val text = rawGet("$base/info")
        return runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw NotMusicAssistantException() }
    }

    private fun rawGet(url: String): String {
        Http.connectClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
            // Only /info is fetched this way: an error there means the address isn't a Music Assistant server.
            if (!r.isSuccessful) throw NotMusicAssistantException("The server answered ${r.code}")
            return r.body?.string().orEmpty()
        }
    }

    internal fun baseUrls(address: String): List<String> {
        val trimmed = address.trim().trimEnd('/')
        if (trimmed.isEmpty()) return emptyList()
        // No scheme means https only. Plain http (a server on a VPN or home network) must be typed
        // out, so the token is never sent unencrypted because an https attempt happened to fail.
        val tries = if ("://" in trimmed) listOf(trimmed) else listOf("https://$trimmed")
        return tries.mapNotNull { it.toHttpUrlOrNull()?.toString()?.trimEnd('/') }
    }

    // ---- Mapping ----------------------------------------------------------------

    internal fun song(e: JsonElement): Song {
        val o = e.obj()
        val seconds = o["duration"].double()?.toLong()
        val artists = o["artists"].list().mapNotNull { it.obj()["name"].string() }
        val album = o["album"].obj()
        val artist0 = o["artists"].list().firstOrNull()?.obj()
        return Song(
            videoId = PREFIX + o["uri"].string().orEmpty(),
            title = o["name"].string().orEmpty() + o["version"].string()?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty(),
            artist = artists.joinToString(", ").ifEmpty { o["artist_str"].string().orEmpty() },
            thumbnailUrl = coverRef(imageId(o) ?: imageId(album)),
            durationText = seconds?.takeIf { it > 0 }?.let { "%d:%02d".format(it / 60, it % 60) },
            artistId = artist0?.get("uri").string()?.let { PREFIX + it },
            albumId = album["uri"].string()?.let { PREFIX + it },
            albumName = album["name"].string(),
            isExplicit = o["metadata"].obj()["explicit"].bool(),
        )
    }

    internal fun browse(e: JsonElement, type: BrowseType): BrowseItem {
        val o = e.obj()
        val subtitle = when (type) {
            BrowseType.ALBUM -> o["artists"].list().mapNotNull { it.obj()["name"].string() }.joinToString(", ")
            BrowseType.PLAYLIST -> o["owner"].string().orEmpty()
            else -> ""
        }
        return BrowseItem(
            browseId = PREFIX + o["uri"].string().orEmpty(),
            title = o["name"].string().orEmpty(),
            subtitle = subtitle,
            thumbnailUrl = coverRef(imageId(o)),
            type = type,
            explicit = o["metadata"].obj()["explicit"].bool() == true,
        )
    }

    /** The first image's proxy id, from `image` or `metadata.images`. */
    private fun imageId(o: JsonObject): String? {
        o["image"].obj()["proxy_id"].string()?.let { return it }
        o["metadata"].obj()["images"].list().firstNotNullOfOrNull { it.obj()["proxy_id"].string() }?.let { return it }
        return null
    }

    internal fun shelfItem(e: JsonElement): ShelfItem? {
        val o = e.obj()
        val uri = o["uri"].string() ?: return null
        val title = o["name"].string().orEmpty()
        val cover = coverRef(imageId(o))
        return when (o["media_type"].string()) {
            "track" -> song(o).let { ShelfItem(it.title, it.artist, it.thumbnailUrl, it.videoId, null) }
            "album" -> ShelfItem(title, o["artists"].list().mapNotNull { it.obj()["name"].string() }.joinToString(", "), cover, null, PREFIX + uri)
            "artist", "playlist" -> ShelfItem(title, "", cover, null, PREFIX + uri)
            else -> null
        }
    }

    internal fun shelvesFrom(feed: JsonElement): List<HomeShelf> = feed.list().mapNotNull { folder ->
        val o = folder.obj()
        val items = o["items"].list().mapNotNull(::shelfItem)
        if (items.isEmpty()) null else HomeShelf(o["name"].string().orEmpty(), items, o["subtitle"].string().orEmpty())
    }

    private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray) ?: emptyList()
    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
    private fun JsonElement?.double(): Double? = (this as? JsonPrimitive)?.doubleOrNull
    private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

    private const val MAX_PAGES = 40
    private const val MAX_ARTIST_FILL = 60
}
