package com.opentune.data.lyrics

import com.opentune.data.Http
import com.opentune.data.ma.MusicAssistant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Needs a Music Assistant whose library holds a track with lyrics in its tags (see MusicAssistantLiveTest for the env). */
class MaLyricsLiveTest {
    @Test fun lyricsComeFromTheServer() = runBlocking {
        val url = System.getenv("MA_LIVE_URL"); val token = System.getenv("MA_LIVE_TOKEN")
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        MusicAssistant.connect(url!!, token!!).getOrThrow()
        LyricsRepository.server = { id -> MusicAssistant.lyrics(id) }
        val song = MusicAssistant.tracks(search = "Tone Lyrics", limit = 1).firstOrNull()
        assumeTrue(song != null)
        val found = LyricsRepository.lyricsFor(song!!.videoId, song.title, song.artist, 20_000)
        assertTrue("$found", found is Lyrics.Synced)
        found as Lyrics.Synced
        assertEquals("Music Assistant", found.source)
        assertEquals("First line of the song", found.lines.first().text)
        assertEquals(1000L, found.lines.first().startMs)
    }
}
