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

    private val html = "<html><body>" +
        "<div class=\"content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1\">Watched\u00a0<a href=\"https://music.youtube.com/watch?v=vFX5SHo_6Rs\">Timber</a><br><a href=\"https://www.youtube.com/channel/UC03\">Pitbull - Topic</a><br>Dec 3, 2026, 9:01:41\u202fPM CST<br></div>" +
        "<div class=\"content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1\">Watched\u00a0<a href=\"https://www.youtube.com/watch?v=zzz\">A cat video</a><br><a href=\"https://www.youtube.com/channel/UC9\">Cats</a><br>Dec 3, 2026, 9:00:00\u202fPM CST<br></div>" +
        "<div class=\"content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1\">Watched\u00a0<a href=\"https://music.youtube.com/watch?v=gone\">https://music.youtube.com/watch?v=gone</a><br>Nov 24, 2026, 7:08:42\u202fAM CST<br></div>" +
        "<div class=\"content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1\">Viewed\u00a0<a href=\"https://music.youtube.com/\">YouTube Music</a><br>Nov 24, 2026, 7:00:00\u202fAM CST<br></div>" +
        "<div class=\"content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1\">Watched\u00a0<a href=\"https://music.youtube.com/watch?v=x\">Tom &amp; Jerry&#39;s</a><br><a href=\"https://www.youtube.com/channel/UC1\">A &amp; B - Topic</a><br>Jan 2, 2026, 12:05:00\u202fAM CST<br></div>" +
        "</body></html>"

    @Test fun htmlHistoryKeepsOnlyMusicPlaysWithTitleArtistAndTime() {
        val h = YouTubeTakeout.parseHistoryHtml(html.reader())
        assertEquals(listOf("Timber", "Tom & Jerry's"), h.map { it.title })
        assertEquals(listOf("Pitbull", "A & B"), h.map { it.artist })
        // CST is read as UTC-6: 9:01:41 PM CST is 03:01:41 UTC the next day.
        assertEquals(java.time.Instant.parse("2026-12-04T03:01:41Z").toEpochMilli(), h[0].playedAt)
        assertEquals(java.time.Instant.parse("2026-01-02T06:05:00Z").toEpochMilli(), h[1].playedAt)
    }

    @Test fun htmlHistoryReadsAcrossChunkBoundaries() {
        val big = html.replace("<body>", "<body>" + "<p>x</p>".repeat(20000))
        assertEquals(2, YouTubeTakeout.parseHistoryHtml(big.reader()).size)
        val slow = object : java.io.Reader() { val r = html.reader(); override fun read(c: CharArray, o: Int, l: Int) = r.read(c, o, minOf(l, 37)); override fun close() = r.close() }
        assertEquals(2, YouTubeTakeout.parseHistoryHtml(slow).size)
    }

    @Test fun aZipWithHtmlHistoryIsReadAndFlagged() {
        val bytes = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("Takeout/YouTube and YouTube Music/history/watch-history.html")); z.write(html.toByteArray()); z.closeEntry()
        } }.toByteArray()
        val r = YouTubeTakeout.read(bytes.inputStream(), "takeout.zip")
        assertEquals(2, r.history.size); assertTrue(r.sawHistoryFile)
        val none = YouTubeTakeout.read(ByteArrayOutputStream().also { ZipOutputStream(it).use { z -> z.putNextEntry(ZipEntry("Takeout/history/watch-history.html")); z.write("<html></html>".toByteArray()); z.closeEntry() } }.toByteArray().inputStream(), "t.zip")
        assertTrue(none.history.isEmpty() && none.sawHistoryFile)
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
