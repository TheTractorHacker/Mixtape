package com.opentune.data.library

import com.opentune.data.DebugLog as Log
import com.opentune.data.MusicRepository
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Likes are Music Assistant's favorites. Liking a Music Assistant song here
 * sets the favorite flag there ([liked]); [sync] makes the Liked list match
 * the server's favorites, so a like made anywhere shows up here too.
 * Songs from other places (files on the phone) stay local.
 */
object MaLikes {
    private const val TAG = "MaLikes"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = Mutex()

    /** When each song was last liked or unliked here, so a read of the server's list that started before can't undo it. */
    private val changedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun liked(song: Song, liked: Boolean) {
        if (!MusicAssistant.isMa(song.videoId)) return
        changedAt[song.videoId] = System.currentTimeMillis()
        scope.launch {
            // Under the same lock as [sync], so a sync that starts after this sees the server's new answer.
            running.withLock {
                runCatching { MusicAssistant.setFavorite(song.videoId, liked) }
                    .onFailure { Log.w(TAG, "Couldn't set the favorite on Music Assistant", it) }
            }
        }
    }

    /** Reads the server's favorites and makes the Liked list agree with them for its songs. */
    fun sync() {
        if (MusicAssistant.server.value == null) return
        scope.launch {
            running.withLock {
                runCatching {
                    val started = System.currentTimeMillis()
                    val favorites = MusicRepository.accountLikedSongs()
                    // A song liked or unliked here while this was reading keeps what was just chosen.
                    LibraryStore.replaceMaLiked(favorites) { id -> (changedAt[id] ?: 0L) >= started - 2_000L }
                }.onFailure { Log.w(TAG, "Couldn't read the favorites from Music Assistant", it) }
            }
        }
    }
}
