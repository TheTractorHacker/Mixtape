package com.opentune.data.history

import com.opentune.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryResumeTest {
    private val song = Song("ma:library://track/1", "Song", "Artist", null, durationText = "4:00")
    private val t0 = 1_800_000_000_000L

    @Test fun aSongCutOffAndTakenUpAgainIsOneListen() {
        History.clear()
        val key = History.record(song, 30_000, now = t0 + 30_000)
        History.updateListened(key, 90_000)              // cut off after a minute and a half
        // Resumed two minutes later; counted again once 30 s more are heard.
        val again = History.record(song, 30_000, now = t0 + 90_000 + 120_000 + 30_000)
        assertEquals(key, again)
        assertEquals(1, History.records.value.size)
        assertEquals(120_000L, History.records.value[0].listenedMs)
        History.updateListened(again, 100_000)
        assertEquals(190_000L, History.records.value[0].listenedMs)
    }

    @Test fun aSongHeardThroughAndPlayedAgainIsTwoListens() {
        History.clear()
        val key = History.record(song, 30_000, now = t0 + 30_000)
        History.updateListened(key, 240_000)
        History.record(song, 30_000, now = t0 + 240_000 + 30_000)
        assertEquals(2, History.records.value.size)
    }

    @Test fun aSongPlayedAgainLongAfterIsTwoListens() {
        History.clear()
        val key = History.record(song, 30_000, now = t0 + 30_000)
        History.updateListened(key, 60_000)
        History.record(song, 30_000, now = t0 + 3_600_000)
        assertEquals(2, History.records.value.size)
        History.clear()
    }
}
