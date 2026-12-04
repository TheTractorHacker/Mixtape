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
    private const val POLL_MS = 1_200L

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

    /** Starts controlling [leaderId] (shown as [name]). */
    fun start(leaderId: String, name: String) {
        job?.cancel()
        _now.value = Now(leaderId, name, "idle", null, "", "", 0, 0, null, 0, 0)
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
        val updated = q["elapsed_time_last_updated"].dbl() ?: 0.0
        var elapsed = ((q["elapsed_time"].dbl() ?: 0.0) * 1000).toLong()
        // Between answers the position keeps running, as the server's own clock says.
        if (state == "playing" && updated > 0) elapsed += ((System.currentTimeMillis() / 1000.0 - updated).coerceIn(0.0, 5.0) * 1000).toLong()
        val title = song?.title ?: item?.get("name").str().orEmpty()
        val duration = ((item?.get("duration").dbl() ?: 0.0) * 1000).toLong()
        val members = (player?.get("group_members") as? JsonArray)?.mapNotNull { it.str() }.orEmpty().filter { it != id }
        _now.value = Now(
            target = id, name = name, state = state, song = song, title = title, artist = song?.artist.orEmpty(),
            durationMs = duration, elapsedMs = elapsed.coerceAtMost(duration.takeIf { it > 0 } ?: Long.MAX_VALUE),
            volume = (player?.get("group_volume") ?: player?.get("volume_level")).dbl()?.toInt(),
            index = q["current_index"].dbl()?.toInt() ?: 0, total = q["items"].dbl()?.toInt() ?: 0, others = members,
        )
    }

    suspend fun playPause() = queueCommand("player_queues/play_pause")
    suspend fun next() = queueCommand("player_queues/next")
    suspend fun previous() = queueCommand("player_queues/previous")

    suspend fun seek(positionMs: Long) {
        val id = _now.value?.target ?: return
        MusicAssistant.command("player_queues/seek", buildJsonObject { put("queue_id", id); put("position", positionMs / 1000) })
        refresh(id, _now.value?.name ?: id)
    }

    /** Volume 0..100 for the speaker, or for its whole group when it leads one. */
    suspend fun setVolume(level: Int) {
        val now = _now.value ?: return
        val command = if (now.others.isNotEmpty()) "players/cmd/group_volume" else "players/cmd/volume_set"
        MusicAssistant.command(command, buildJsonObject { put("player_id", now.target); put("volume_level", level.coerceIn(0, 100)) })
        _now.value = now.copy(volume = level.coerceIn(0, 100))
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
        refresh(now.target, now.name)
    }

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.dbl(): Double? = (this as? JsonPrimitive)?.doubleOrNull
}
