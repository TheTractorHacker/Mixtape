package com.opentune.data.ma

import com.opentune.data.model.Song
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The other players Music Assistant knows (speakers, Home Assistant media players, groups): send what's
 * playing to one, or to several at once. Several selected speakers are grouped so they play in sync,
 * which is how one song is broadcast through a house.
 */
object MaSpeakers {
    data class Speaker(val id: String, val name: String, val state: String?, val isGroup: Boolean)

    /** Players you can send music to. This phone's own two players (listening and saving) are left out. */
    suspend fun list(includeOwn: Boolean = false): List<Speaker> {
        val all = MusicAssistant.command("players/all") as? JsonArray ?: return emptyList()
        return all.map { it.jsonObject }.filter { p ->
            val name = p["name"].str().orEmpty()
            p["available"].bool() != false && p["enabled"].bool() != false && p["hide_in_ui"].bool() != true &&
                (includeOwn || !(name.startsWith("Mixtape (") || name.startsWith("Mixtape downloads (") || name.startsWith("Mixtape cast (")))
        }.mapNotNull { p ->
            val id = p["player_id"].str() ?: return@mapNotNull null
            Speaker(id, p["name"].str() ?: id, p["playback_state"].str(), p["type"].str() == "group")
        }.sortedBy { it.name.lowercase() }
    }

    /**
     * Plays [songs] on [speakers], from [startIndex], replacing what they were playing. With several speakers,
     * the first leads and the rest join it as a synchronised group. Only Music Assistant songs can be sent.
     * Returns how many songs were sent.
     */
    suspend fun playOn(speakers: List<String>, songs: List<Song>, startIndex: Int, positionMs: Long): Int {
        require(speakers.isNotEmpty()) { "Pick a speaker" }
        val uris = songs.drop(startIndex.coerceAtLeast(0)).filter { MusicAssistant.isMa(it.videoId) }.map { MusicAssistant.uriOf(it.videoId) }
        if (uris.isEmpty()) throw IOException("Only songs from Music Assistant can be sent to a speaker")
        val leader = speakers.first()
        if (speakers.size > 1) {
            MusicAssistant.command("players/cmd/group_many", buildJsonObject {
                put("target_player", leader)
                put("child_player_ids", JsonArray(speakers.drop(1).map(::JsonPrimitive)))
            })
        }
        MusicAssistant.command("player_queues/play_media", buildJsonObject {
            put("queue_id", leader)
            put("media", JsonArray(uris.map(::JsonPrimitive)))
            put("option", "replace")
        })
        if (positionMs > 2_000 && MusicAssistant.isMa(songs.getOrNull(startIndex)?.videoId)) {
            runCatching {
                kotlinx.coroutines.delay(1_500)
                MusicAssistant.command("player_queues/seek", buildJsonObject { put("queue_id", leader); put("position", positionMs / 1000) })
            }
        }
        return uris.size
    }

    /** Takes [speakers] out of any group they were in, so each plays on its own again. */
    suspend fun ungroup(speakers: List<String>) {
        speakers.forEach { MusicAssistant.command("players/cmd/ungroup", buildJsonObject { put("player_id", it) }) }
    }

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.contentOrNull != null }?.contentOrNull
    private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
}
