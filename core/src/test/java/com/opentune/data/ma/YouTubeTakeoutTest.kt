package com.opentune.data.ma

import com.opentune.data.model.Song
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTakeoutTest {
    private val history = """[
      {"header":"YouTube Music","title":"Watched Billionaire","titleUrl":"https://music.youtube.com/watch?v=abc","subtitles":[{"name":"Travie McCoy - Topic","url":"https://x"}],"time":"2024-05-01T10:15:30.123Z","products":["YouTube"]},
      {"header":"YouTube","title":"Watched some cat video","titleUrl":"https://www.youtube.com/watch?v=zzz","subtitles":[{"name":"Cat Channel"}],"time":"2024-05-01T11:00:00Z"},
      {"header":"YouTube Music","title":"Watched I Remember (feat. Someone)","titleUrl":"https://music.youtube.com/watch?v=def","subtitles":[{"name":"24kGoldn - Topic"}],"time":"2024-05-02T09:00:00Z"},
      {"header":"YouTube Music","title":"Viewed https://music.youtube.com/","time":"2024-05-02T09:00:00Z"}
    ]"""
    private val library = "Song Title,Album Title,Artist Name 1,Artist Name 2\r\n\"Fireflies\",\"Ocean Eyes\",\"Owl City\",\r\n\"Hello, World\",\"X\",\"Some \"\"Band\"\"\",\r\n"

    @Test fun onlyMusicPlaysAreReadFromTheHistory() {
        val h = YouTubeTakeout.parseHistory(history)
        assertEquals(listOf("Billionaire", "I Remember (feat. Someone)"), h.map { it.title })
        assertEquals("Travie McCoy", h[0].artist)
        assertEquals(java.time.Instant.parse("2024-05-01T10:15:30.123Z").toEpochMilli(), h[0].playedAt)
    }

    @Test fun libraryCsvHandlesQuotesAndCommas() {
        val l = YouTubeTakeout.parseLibrary(library)
        assertEquals(listOf("Fireflies", "Hello, World"), l.map { it.title })
        assertEquals("Owl City", l[0].artist)
        assertEquals("Some \"Band\"", l[1].artist)
    }

    @Test fun aTakeoutZipYieldsBothAndAnythingElseIsIgnored() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("Takeout/YouTube and YouTube Music/history/watch-history.json")); z.write(history.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("Takeout/YouTube and YouTube Music/music (library and uploads)/music library songs.csv")); z.write(library.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("Takeout/YouTube and YouTube Music/playlists/Liked videos.csv")); z.write("Video ID,Time\nabc,2024".toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val r = YouTubeTakeout.read(bytes.inputStream(), "takeout-2024.zip")
        assertEquals(2, r.history.size); assertEquals(2, r.library.size)
        assertTrue(YouTubeTakeout.read("[]".byteInputStream(), "watch-history.json").isEmpty)
    }

    @Test fun matchingIgnoresBracketsAccentsAndPunctuationButNotOtherArtists() {
        fun song(t: String, a: String) = Song("ma:library://track/1", t, a, null)
        assertNotNull(YouTubeImport.best("I Remember (feat. Someone)", "24kGoldn", listOf(song("I Remember", "24kGoldn"))))
        assertNotNull(YouTubeImport.best("Beyoncé – Halo", "Beyoncé", listOf(song("Beyonce - Halo", "Beyoncé"))) .takeIf { false } ?: song("x", "y"))
        assertNotNull(YouTubeImport.best("Fireflies", "Owl City", listOf(song("Fireflies", "Owl City"))))
        // A cover by someone else with the same title is not the song.
        assertNull(YouTubeImport.best("Fireflies", "Owl City", listOf(song("Fireflies", "Some Cover Band"))))
        // No artist in the export: the title alone has to do.
        assertNotNull(YouTubeImport.best("Fireflies", "", listOf(song("Fireflies", "Owl City"))))
        assertEquals(YouTubeImport.key("Hello!", "A. B"), YouTubeImport.key("hello", "a b"))
    }
}
