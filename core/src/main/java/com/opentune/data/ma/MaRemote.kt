package com.opentune.data.ma

import com.opentune.data.DebugLog as Log
import com.opentune.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * This phone as the remote control of a speaker (or a group) Music Assistant is playing on: what's playing,
 * play/pause, skip, seek and volume, kept current by asking the server a little more than once a second
 * while a speaker is playing and the app is on screen, and every few seconds otherwise. The music itself no
 * longer passes through this phone.
 */
object MaRemote {
    private const val TAG = "MaRemote"
    private const val POLL_MS = 900L
    /** Paused, or playing with the app in the background (the notification only needs the song). */
    private const val SLOW_POLL_MS = 5_000L
    /** Paused with the app in the background: hardly anything to keep up with. */
    private const val IDLE_POLL_MS = 10_000L
    /** After a button, the screen keeps what it showed for this long, so a slow answer doesn't flip it back. */
    private const val HOLD_MS = 1_500L

    data class Now(
        val target: String,
        val name: String,
        val state: String,
        val song: Song?,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val elapsedMs: Long,
        val volume: Int?,
        val index: Int,
        val total: Int,
        val others: List<String> = emptyList(),
    ) {
        val playing get() = state == "playing"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** Whether the app is on screen; set at start-up. The poll slows down while it isn't. */
    @Volatile var foreground: () -> Boolean = { true }
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /**
     * Each read of the speaker is numbered, and so is each command sent to it. An answer that set out before a newer
     * answer was shown, or before a command, is out of date when it lands and is dropped, so a slow reply never puts
     * back what the screen showed before.
     */
    private val sequence = AtomicLong()
    @Volatile private var shownSeq = 0L
    @Volatile private var commandSeq = 0L
    private fun commandSent() { commandSeq = sequence.incrementAndGet() }
    private val _now = MutableStateFlow<Now?>(null)
    val now: StateFlow<Now?> = _now.asStateFlow()

    // The position runs on this phone's clock between answers (the server's clock may differ by seconds).
    @Volatile private var anchorMs = 0L
    @Volatile private var anchorAt = 0L
    @Volatile private var holdUntil = 0L

    /** Where the speaker is in the song, right now. */
    fun positionNow(): Long? {
        val n = _now.value ?: return null
        val moved = if (n.playing) (System.nanoTime() - anchorAt) / 1_000_000 else 0L
        val at = anchorMs + moved
        return if (n.durationMs > 0) at.coerceIn(0L, n.durationMs) else at.coerceAtLeast(0L)
    }

    private fun anchor(ms: Long) { anchorMs = ms; anchorAt = System.nanoTime() }

    /** Nudges the volume by [delta] percent: the phone's volume keys while a speaker is controlled. */
    suspend fun nudgeVolume(delta: Int) { setVolume((_now.value?.volume ?: 0) + delta) }

    /** Asks the speaker for its state at once, e.g. when the app comes back on screen. */
    fun wake() { wake.trySend(Unit) }

    /**
     * The server says the player [id] changed, or (with [seconds]) that its queue is now that far into the song. The
     * position alone is only worth a read when it isn't where this phone expects: someone sought elsewhere.
     */
    fun serverChanged(id: String, seconds: Double?) {
        val n = _now.value ?: return
        if (id != n.target && id !in n.others) return
        if (seconds != null && kotlin.math.abs((positionNow() ?: 0L) - (seconds * 1000).toLong()) < 2_500) return
        wake()
    }

    /** Reads the speaker's state now, rather than at the next poll. */
    suspend fun refreshNow() { val n = _now.value ?: return; refresh(n.target, n.name) }

    /** Adds [song] to the speaker's queue: after the current one, or at the end. */
    suspend fun enqueue(song: Song, next: Boolean) {
        val n = _now.value ?: return
        MusicAssistant.command("player_queues/play_media", buildJsonObject {
            put("queue_id", n.target); put("media", MusicAssistant.uriOf(song.videoId)); put("option", if (next) "next" else "add")
        })
    }

    /** Starts controlling [leaderId] (shown as [name]). */
    fun start(leaderId: String, name: String) {
        job?.cancel()
        synchronized(this) { _now.value = Now(leaderId, name, "idle", null, "", "", 0, 0, null, 0, 0) }
        anchor(0); holdUntil = 0
        job = scope.launch {
            while (isActive) {
                runCatching { refresh(leaderId, name) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Log.w(TAG, "refresh failed: ${it.message}") }
                withTimeoutOrNull(pollInterval(_now.value?.playing == true, foreground(), MaEvents.live)) { wake.receive() }
                // Changes come in bursts (a new song is several events): one read covers them.
                delay(200)
            }
        }
    }

    /** Stops controlling; the speaker carries on as it was. */
    fun stop() {
        job?.cancel(); job = null
        synchronized(this) { _now.value = null }
    }

    /** How long to wait before reading the speaker again. */
    internal fun pollInterval(playing: Boolean, onScreen: Boolean, live: Boolean = false): Long = when {
        // The server says when something changes: asking is only a safety net.
        live -> if (playing && onScreen) SLOW_POLL_MS else IDLE_POLL_MS * 3
        playing && onScreen -> POLL_MS
        playing || onScreen -> SLOW_POLL_MS
        else -> IDLE_POLL_MS
    }

    private suspend fun refresh(id: String, name: String) {
        val mine = sequence.incrementAndGet()
        val q = MusicAssistant.command("player_queues/get", buildJsonObject { put("queue_id", id) }).jsonObject
        val player = runCatching { MusicAssistant.command("players/get", buildJsonObject { put("player_id", id) }).jsonObject }.getOrNull()
        val item = (q["current_item"] as? JsonObject)
        val track = item?.get("media_item") as? JsonObject
        val song = track?.let { runCatching { MusicAssistant.song(it) }.getOrNull() }
        val state = q["state"].str() ?: "idle"
        val title = song?.title ?: item?.get("name").str().orEmpty()
        val duration = ((item?.get("duration").dbl() ?: 0.0) * 1000).toLong()
        val members = (player?.get("group_members") as? JsonArray)?.mapNotNull { it.str() }.orEmpty().filter { it != id }
        synchronized(this) {
            // Control stopped or moved to another speaker while this was asked; or a newer answer, or a command, came since.
            if (_now.value?.target != id || mine < shownSeq || mine < commandSeq) return
            shownSeq = mine
            show(id, name, q, player, song, state, title, duration, members)
        }
    }

    private fun show(id: String, name: String, q: JsonObject, player: JsonObject?, song: Song?, state: String, title: String, duration: Long, members: List<String>) {
        // The server counts the second it last updated; half a second on is nearer the truth.
        val reported = ((q["elapsed_time"].dbl() ?: 0.0) * 1000).toLong() + if (state == "playing") 500 else 0
        val before = _now.value
        val held = System.currentTimeMillis() < holdUntil && before != null
        val shown = if (held) before!!.state else state
        // Our own running position stands unless the server is clearly elsewhere (a seek, a new song).
        if (!held) {
            val sameSong = before?.song?.videoId == song?.videoId
            val predicted = positionNow() ?: 0L
            if (!sameSong || state != "playing" || kotlin.math.abs(reported - predicted) > 1_500) anchor(reported)
        }
        _now.value = Now(
            target = id, name = name, state = shown, song = song, title = title, artist = song?.artist.orEmpty(),
            durationMs = duration, elapsedMs = anchorMs.coerceAtMost(duration.takeIf { it > 0 } ?: Long.MAX_VALUE),
            volume = (player?.get("group_volume") ?: player?.get("volume_level")).dbl()?.toInt(),
            index = q["current_index"].dbl()?.toInt() ?: 0, total = q["items"].dbl()?.toInt() ?: 0, others = members,
        )
    }

    suspend fun playPause() {
        val n = _now.value ?: return
        // The button answers at once; the server confirms a moment later.
        anchor(positionNow() ?: 0L)
        holdUntil = System.currentTimeMillis() + HOLD_MS
        commandSent()
        _now.value = n.copy(state = if (n.playing) "paused" else "playing")
        queueCommand("player_queues/play_pause")
    }

    suspend fun next() { goTo("player_queues/next", +1) }
    suspend fun previous() { goTo("player_queues/previous", -1) }

    private suspend fun goTo(command: String, step: Int) {
        val n = _now.value ?: return
        anchor(0)
        holdUntil = System.currentTimeMillis() + HOLD_MS
        commandSent()
        _now.value = n.copy(index = (n.index + step).coerceAtLeast(0), elapsedMs = 0)
        queueCommand(command)
    }

    suspend fun seek(positionMs: Long) {
        val id = _now.value?.target ?: return
        anchor(positionMs)
        holdUntil = System.currentTimeMillis() + HOLD_MS
        commandSent()
        _now.value = _now.value?.copy(elapsedMs = positionMs)
        MusicAssistant.command("player_queues/seek", buildJsonObject { put("queue_id", id); put("position", positionMs / 1000) })
        settle(id)
    }

    /** [seek], from code that can't wait for it (the lock screen's seek bar). */
    fun seekSoon(positionMs: Long) { scope.launch { runCatching { seek(positionMs.coerceAtLeast(0L)) }.onFailure { Log.w(TAG, "seek failed: ${it.message}") } } }

    /**
     * Plays [song], row [index] of the phone's copy of the speaker's queue, on the speaker from [positionMs]. The copy
     * leaves out entries it couldn't read, so the row is matched to the speaker's queue by song, nearest [index] first;
     * a song the speaker's queue doesn't have is played there now.
     */
    suspend fun playQueueItem(index: Int, song: Song, positionMs: Long) {
        val n = _now.value ?: return
        if (!MusicAssistant.isMa(song.videoId)) return
        val items = MusicAssistant.command("player_queues/items", buildJsonObject {
            put("queue_id", n.target); put("limit", 500); put("offset", 0)
        }) as? JsonArray
        val ids = items?.map { (it as? JsonObject)?.get("media_item")?.let { t -> runCatching { MusicAssistant.song(t).videoId }.getOrNull() } }.orEmpty()
        val at = queueIndexFor(ids, song.videoId, index)
        anchor(positionMs)
        holdUntil = System.currentTimeMillis() + HOLD_MS
        commandSent()
        _now.value = n.copy(song = song, title = song.title, artist = song.artist, index = at ?: n.index, elapsedMs = positionMs, state = "playing")
        if (at != null) {
            MusicAssistant.command("player_queues/play_index", buildJsonObject {
                put("queue_id", n.target); put("index", at); put("seek_position", positionMs / 1000)
            })
        } else {
            MusicAssistant.command("player_queues/play_media", buildJsonObject {
                put("queue_id", n.target); put("media", MusicAssistant.uriOf(song.videoId)); put("option", "play")
            })
        }
        settle(n.target)
    }

    /** Where [songId] is in the speaker's queue [ids]: the occurrence nearest [near], or null when it isn't there. */
    internal fun queueIndexFor(ids: List<String?>, songId: String, near: Int): Int? =
        ids.indices.filter { ids[it] == songId }.minByOrNull { kotlin.math.abs(it - near) }

    /** Volume 0..100 for the speaker, or for its whole group when it leads one. */
    suspend fun setVolume(level: Int) {
        val now = _now.value ?: return
        val command = if (now.others.isNotEmpty()) "players/cmd/group_volume" else "players/cmd/volume_set"
        _now.value = now.copy(volume = level.coerceIn(0, 100))
        MusicAssistant.command(command, buildJsonObject { put("player_id", now.target); put("volume_level", level.coerceIn(0, 100)) })
    }

    /** The speaker's queue as songs, with where it is and how far in, to carry on playing on the phone. */
    suspend fun queueForPhone(): Triple<List<Song>, Int, Long>? {
        val now = _now.value ?: return null
        val items = MusicAssistant.command("player_queues/items", buildJsonObject {
            put("queue_id", now.target); put("limit", 500); put("offset", 0)
        }) as? JsonArray ?: return null
        val songs = items.mapNotNull { (it.jsonObject["media_item"] as? JsonObject)?.let { t -> runCatching { MusicAssistant.song(t) }.getOrNull() } }
        if (songs.isEmpty()) return null
        return Triple(songs, now.index.coerceIn(0, songs.lastIndex), now.elapsedMs)
    }

    /** Pauses the speaker, e.g. once the music has moved back to the phone. */
    suspend fun pauseSpeaker() {
        val id = _now.value?.target ?: return
        runCatching { MusicAssistant.command("player_queues/pause", buildJsonObject { put("queue_id", id) }) }
    }

    private suspend fun queueCommand(command: String) {
        val now = _now.value ?: return
        MusicAssistant.command(command, buildJsonObject { put("queue_id", now.target) })
        settle(now.target)
    }

    /** Asks again shortly after a command, so the screen catches up with the server without waiting for the next poll. */
    private suspend fun settle(id: String) {
        for (wait in longArrayOf(250, 600)) {
            delay(wait)
            if (_now.value?.target != id) return
            runCatching { refresh(id, _now.value?.name ?: id) }
        }
    }

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.dbl(): Double? = (this as? JsonPrimitive)?.doubleOrNull
}
