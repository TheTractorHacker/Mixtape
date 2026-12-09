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
 * while a speaker is being controlled. The music itself no longer passes through this phone.
 */
object MaRemote {
    private const val TAG = "MaRemote"
    private const val POLL_MS = 900L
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
        _now.value = Now(leaderId, name, "idle", null, "", "", 0, 0, null, 0, 0)
        anchor(0); holdUntil = 0
        job = scope.launch {
            while (isActive) {
                runCatching { refresh(leaderId, name) }.onFailure { Log.w(TAG, "refresh failed: ${it.message}") }
                delay(POLL_MS)
            }
        }
    }

    /** Stops controlling; the speaker carries on as it was. */
    fun stop() {
        job?.cancel(); job = null
        _now.value = null
    }

    private suspend fun refresh(id: String, name: String) {
        val q = MusicAssistant.command("player_queues/get", buildJsonObject { put("queue_id", id) }).jsonObject
        val player = runCatching { MusicAssistant.command("players/get", buildJsonObject { put("player_id", id) }).jsonObject }.getOrNull()
        val item = (q["current_item"] as? JsonObject)
        val track = item?.get("media_item") as? JsonObject
        val song = track?.let { runCatching { MusicAssistant.song(it) }.getOrNull() }
        val state = q["state"].str() ?: "idle"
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
        val title = song?.title ?: item?.get("name").str().orEmpty()
        val duration = ((item?.get("duration").dbl() ?: 0.0) * 1000).toLong()
        val members = (player?.get("group_members") as? JsonArray)?.mapNotNull { it.str() }.orEmpty().filter { it != id }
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
        _now.value = n.copy(state = if (n.playing) "paused" else "playing")
        queueCommand("player_queues/play_pause")
    }

    suspend fun next() { goTo("player_queues/next", +1) }
    suspend fun previous() { goTo("player_queues/previous", -1) }

    private suspend fun goTo(command: String, step: Int) {
        val n = _now.value ?: return
        anchor(0)
        holdUntil = System.currentTimeMillis() + HOLD_MS
        _now.value = n.copy(index = (n.index + step).coerceAtLeast(0), elapsedMs = 0)
        queueCommand(command)
    }

    suspend fun seek(positionMs: Long) {
        val id = _now.value?.target ?: return
        anchor(positionMs)
        holdUntil = System.currentTimeMillis() + HOLD_MS
        _now.value = _now.value?.copy(elapsedMs = positionMs)
        MusicAssistant.command("player_queues/seek", buildJsonObject { put("queue_id", id); put("position", positionMs / 1000) })
        settle(id)
    }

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
