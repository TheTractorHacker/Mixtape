package com.opentune.desktop.mx

import com.opentune.data.model.Song
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What was playing when Mixtape closed, kept in the profile folder so the next start can pick it up. */
internal object Session {
    /** Tests keep this in a temporary folder. */
    internal var home: android.content.Context? = null
    private val prefs get() = (home ?: appContext).getSharedPreferences("mixtape_session", 0)
    private val json = Json { ignoreUnknownKeys = true }
    private val songs = ListSerializer(Song.serializer())
    /** Songs around the current one are enough; a whole library queue isn't worth writing every few seconds. */
    private const val KEEP_BEFORE = 20
    private const val KEEP_AFTER = 180

    fun save(st: Player.State) {
        if (st.queue.isEmpty() || st.index < 0) return
        runCatching {
            val from = (st.index - KEEP_BEFORE).coerceAtLeast(0)
            val slice = st.queue.subList(from, (st.index + KEEP_AFTER).coerceAtMost(st.queue.size))
            prefs.edit()
                .putString("queue", json.encodeToString(songs, slice))
                .putString("index", (st.index - from).toString())
                .putString("position", st.positionMs.toString())
                .putString("duration", st.durationMs.toString())
                .apply()
        }
    }

    /** Puts the saved queue into [player], paused at the saved spot. */
    fun restoreInto(player: Player) {
        runCatching {
            val queue = json.decodeFromString(songs, prefs.getString("queue", null) ?: return)
            player.restore(queue, prefs.getString("index", null)?.toIntOrNull() ?: 0, prefs.getString("position", null)?.toLongOrNull() ?: 0, prefs.getString("duration", null)?.toLongOrNull() ?: 0)
        }
    }
}
