package com.opentune.data.ma

import com.opentune.data.DebugLog as Log
import com.opentune.data.Http
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * A live connection to Music Assistant (`/ws`), over which the server says what changed: a speaker, a queue, a like,
 * a play, the library. It's what keeps the app in step without asking over and over. Commands still go over HTTP,
 * and everything still works (only slower) while this is down.
 *
 * It's open while wanted: the app on screen, or a speaker being controlled.
 */
object MaEvents {
    private const val TAG = "MaEvents"

    enum class Kind { SPEAKER, SPEAKER_TIME, FAVORITE, PLAY, LIBRARY }

    /** What an event is about, or null for one the app has no use for. */
    fun kindsOf(event: String): Set<Kind> = when (event) {
        "player_added", "player_removed", "player_updated", "queue_added", "queue_updated", "queue_items_updated" -> setOf(Kind.SPEAKER)
        "queue_time_updated" -> setOf(Kind.SPEAKER_TIME)
        "favorite_updated" -> setOf(Kind.FAVORITE)
        "media_item_played", "playlog_updated" -> setOf(Kind.PLAY)
        "media_item_added", "media_item_deleted", "music_sync_completed" -> setOf(Kind.LIBRARY)
        else -> emptySet()
    }

    /** True while the server is telling us of changes, so nothing needs asking often. */
    @Volatile var live = false
        private set

    private val _players = MutableStateFlow(0)
    /** Goes up when a player appears, goes or changes. */
    val players: StateFlow<Int> = _players.asStateFlow()

    private val _library = MutableStateFlow(0)
    /** Goes up (at most every few seconds) when music is added to or removed from the library. */
    val library: StateFlow<Int> = _library.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A speaker event: its id, and the position in seconds when that is all that changed. */
    @Volatile var onSpeaker: (id: String, seconds: Double?) -> Unit = { _, _ -> }
    @Volatile var onFavorite: () -> Unit = {}
    @Volatile var onPlay: () -> Unit = {}
    /** The connection has just come up: whatever changed while it was down has been missed. */
    @Volatile var onLive: () -> Unit = {}

    private var favorite: kotlinx.coroutines.Job? = null
    private var libraryChange: kotlinx.coroutines.Job? = null

    /** Keeps the connection while [wanted] says so, to whichever address and token are in use. */
    fun start(wanted: Flow<Boolean>) {
        scope.launch {
            combine(MusicAssistant.server, wanted) { s, w -> s?.takeIf { w }?.let { it.url to it.token } }
                .distinctUntilChanged()
                .collectLatest { target ->
                    if (target == null) return@collectLatest
                    var wait = 1_000L
                    while (isActive) {
                        if (listen(target.first, target.second)) wait = 1_000L
                        delay(wait)
                        wait = (wait * 2).coerceAtMost(60_000L)
                    }
                }
        }
    }

    /** One connection, until it drops (or the caller is cancelled). True when it got as far as being signed in. */
    private suspend fun listen(base: String, token: String): Boolean {
        if (runCatching { MusicAssistant.requireSameServer(base, fresh = true) }.isFailure) return false
        val done = CompletableDeferred<Unit>()
        var signedIn = false
        val client = Http.client.newBuilder().pingInterval(30, TimeUnit.SECONDS).build()
        val socket = try {
            client.newWebSocket(Request.Builder().url("$base/ws").build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(buildJsonObject {
                        put("message_id", "auth"); put("command", "auth")
                        put("args", buildJsonObject { put("token", token) })
                    }.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                    if (msg["message_id"].str() == "auth") {
                        if (msg["result"] is JsonObject) { signedIn = true; live = true; onLive(); _players.update { it + 1 } }
                        else { Log.w(TAG, "the server refused the live connection"); webSocket.close(1000, null); done.complete(Unit) }
                        return
                    }
                    if (signedIn) handle(msg)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); done.complete(Unit) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { done.complete(Unit) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.d(TAG, "live connection failed: ${t.javaClass.simpleName}"); done.complete(Unit)
                }
            })
        } catch (e: IllegalArgumentException) {
            return false
        }
        try { done.await() } finally { live = false; socket.cancel() }
        return signedIn
    }

    private fun handle(msg: JsonObject) {
        val event = msg["event"].str() ?: return
        for (kind in kindsOf(event)) when (kind) {
            Kind.SPEAKER -> {
                if (event.startsWith("player_")) _players.update { it + 1 }
                msg["object_id"].str()?.let { onSpeaker(it, null) }
            }
            Kind.SPEAKER_TIME -> {
                val seconds = (msg["data"] as? JsonPrimitive)?.doubleOrNull ?: continue
                msg["object_id"].str()?.let { onSpeaker(it, seconds) }
            }
            // Several often come together (an album liked, a scan): one read after they settle.
            Kind.FAVORITE -> { favorite?.cancel(); favorite = scope.launch { delay(1_500); onFavorite() } }
            Kind.PLAY -> onPlay()
            Kind.LIBRARY -> if (libraryChange?.isActive != true) libraryChange = scope.launch { delay(5_000); _library.update { it + 1 } }
        }
    }

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
}
