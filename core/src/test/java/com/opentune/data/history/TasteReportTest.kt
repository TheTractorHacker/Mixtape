package com.opentune.data.history

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteReportTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private val utc = TimeZone.getTimeZone("UTC")
    private fun play(id: String, artist: String, daysAgo: Int, listened: Long = 200_000, imported: Boolean = false) =
        PlayRecord(id, "Song $id", artist, playedAt = now - daysAgo * day, listenedMs = listened, fromAccount = imported)

    @Test fun emptyHistoryIsEmpty() {
        assertTrue(TasteReport.build(emptyList(), now = now).isEmpty)
    }

    @Test fun countsWhereThePlaysCameFromAndSpanTheyCover() {
        val records = listOf(play("a", "X", 1000, imported = true), play("a", "X", 900, imported = true), play("b", "Y", 2))
        val r = TasteReport.build(records, now = now, zone = utc)
        assertEquals(3, r.totalPlays); assertEquals(2, r.importedPlays)
        assertEquals(2, r.songCount); assertEquals(2, r.artistCount)
        assertEquals(now - 1000 * day, r.firstAt); assertEquals(now - 2 * day, r.lastAt)
    }

    @Test fun rankingMatchesTheSpeedDialAndExplainsItself() {
        val loved = (0 until 30).map { play("loved", "Old Band", 400 + it * 12, imported = true) }
        val records = loved + play("oneoff", "New Band", 2)
        val r = TasteReport.build(records, liked = setOf("loved"), now = now, zone = utc)
        assertEquals("Song loved", r.topSongs.first().title)
        assertEquals(SpeedDial.fromHistory(records, now, liked = setOf("loved")).map { it.videoId }, r.topSongs.map { "loved".takeIf { _ -> false } ?: it.title.removePrefix("Song ") })
        assertTrue(r.topSongs.first().reason().startsWith("30 plays"))
        assertTrue(r.topSongs.first().reason().endsWith("hearted"))
        assertEquals("Old Band", r.topArtists.first().title)
    }

    @Test fun skipsAreLeftOutAndMeasured() {
        val r = TasteReport.build(listOf(play("a", "X", 1), play("a", "X", 2), play("b", "Y", 1, listened = 3_000)), now = now, zone = utc)
        assertEquals(2, r.totalPlays)
        assertEquals(1.0 / 3.0, r.skippedShare, 0.001)
    }

    @Test fun findsWhenYouListen() {
        val noon = (now / day) * day + 12 * 3_600_000L
        val records = (0 until 5).map { PlayRecord("s$it", "S $it", "A", playedAt = noon - it * day, listenedMs = 100_000) }
        val r = TasteReport.build(records, now = now, zone = utc)
        assertEquals(12, r.peakHour)
        assertTrue(r.byYear.isNotEmpty())
    }
}
