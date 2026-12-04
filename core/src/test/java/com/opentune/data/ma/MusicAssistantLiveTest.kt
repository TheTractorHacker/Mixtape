package com.opentune.data.ma

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs only against a real server: MA_LIVE_URL=http://host:8095 MA_LIVE_TOKEN=... ./gradlew :core:testDebugUnitTest */
class MusicAssistantLiveTest {
    private val url = System.getenv("MA_LIVE_URL")
    private val token = System.getenv("MA_LIVE_TOKEN")

    @Test fun libraryBrowseSearchAndLikes() = runBlocking {
        assumeTrue(url != null && token != null)
        com.opentune.data.Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        MusicAssistant.connect(url!!, token!!).getOrThrow()
        val tracks = MusicAssistant.tracks(limit = 5)
        assertTrue(tracks.isNotEmpty())
        val album = MusicAssistant.albums(limit = 1).first()
        assertTrue(MusicAssistant.albumTracks(album.browseId).isNotEmpty())
        assertTrue(MusicAssistant.search(tracks[0].title.take(4)).songs.isNotEmpty())
        MusicAssistant.setFavorite(tracks[0].videoId, true)
        assertTrue(MusicAssistant.tracks(favorite = true).any { it.videoId == tracks[0].videoId })
        MusicAssistant.setFavorite(tracks[0].videoId, false)
        assertEquals(false, MusicAssistant.tracks(favorite = true).any { it.videoId == tracks[0].videoId })
        MusicAssistant.markPlayed(tracks[0].videoId, 20, true)
        assertTrue(MusicAssistant.recentlyPlayed().isNotEmpty())
        MusicAssistant.home()
        assertTrue(MusicAssistant.connect(url!!, "bad-token").isFailure)
    }
}
