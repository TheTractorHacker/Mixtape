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

    fun liked(song: Song, liked: Boolean) {
        if (!MusicAssistant.isMa(song.videoId)) return
        scope.launch {
            runCatching { MusicAssistant.setFavorite(song.videoId, liked) }
                .onFailure { Log.w(TAG, "Couldn't set the favorite on Music Assistant", it) }
        }
    }

    /** Reads the server's favorites and makes the Liked list agree with them for its songs. */
    fun sync() {
        if (MusicAssistant.server.value == null) return
        scope.launch {
            running.withLock {
                runCatching {
                    val favorites = MusicRepository.accountLikedSongs()
                    LibraryStore.replaceMaLiked(favorites)
                }.onFailure { Log.w(TAG, "Couldn't read the favorites from Music Assistant", it) }
            }
        }
    }
}
