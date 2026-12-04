package com.opentune.data.ma

import com.opentune.data.Http
import com.opentune.data.history.History
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Needs a Music Assistant holding "Tone 1/2/3" by "Test Artist" (see MusicAssistantLiveTest). */
class YouTubeImportLiveTest {
    @Test fun matchesAgainstTheServerAndAddsHistoryAndFavorites() = runBlocking {
        val url = System.getenv("MA_LIVE_URL"); val token = System.getenv("MA_LIVE_TOKEN")
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        MusicAssistant.connect(url!!, token!!).getOrThrow()
        val t = System.currentTimeMillis()
        val data = YouTubeTakeout.Result(
            history = listOf(
                YouTubeTakeout.Entry("Tone 1", "Test Artist", t - 3 * 86_400_000L), YouTubeTakeout.Entry("Tone 1", "Test Artist", t - 2 * 86_400_000L),
                YouTubeTakeout.Entry("Tone 2 (feat. Nobody)", "Test Artist", t - 86_400_000L), YouTubeTakeout.Entry("A Song You Do Not Own", "Nobody", t),
            ),
            library = listOf(YouTubeTakeout.Entry("Tone 3", "Test Artist")),
        )
        val before = History.records.value.size
        var last = YouTubeImport.Progress(0, 0, 0)
        val out = YouTubeImport.run(data, history = true, favorites = true) { last = it }
        assertEquals(3, out.plays)
        assertEquals(2, out.historySongs)
        assertEquals(1, out.favorites)
        assertEquals(1, out.unmatchedSongs)
        assertEquals(before + 3, History.records.value.size)
        // Importing the same export again adds nothing.
        assertEquals(0, YouTubeImport.run(data, history = true, favorites = false) { }.plays)
        assertTrue(MusicAssistant.tracks(favorite = true).any { it.title == "Tone 3" })
        MusicAssistant.setFavorite("ma:library://track/3", false)
    }
}
