package com.opentune.data.history

import com.opentune.data.ma.MusicAssistant
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class HistorySyncTest {
    private fun <T : Any> assertNotNull(v: T?): T { org.junit.Assert.assertNotNull(v); return v!! }

    private val row = """{"id":9,"userid":"u","item_id":"697","provider":"library","media_type":"track","name":"Before I Die",
        "image":{"type":"thumb","path":"a/b.opus","provider":"fs","remotely_accessible":false,"proxy_id":null},
        "artists":[{"item_id":"395","provider":"library","name":"BoyWithUke","uri":"library://artist/395","media_type":"artist"}],
        "timestamp":1797189791.783001,"seconds_played":112,"fully_played":1}"""

    @Test fun readsAServerRow() {
        val p = assertNotNull(MusicAssistant.playOf(Json.parseToJsonElement(row)))
        assertEquals("ma:library://track/697", p.id)
        assertEquals("Before I Die", p.title)
        assertEquals("BoyWithUke", p.artist)
        assertEquals(1797189791783L, p.playedAt)
        assertEquals(112, p.seconds)
        assertTrue(p.fullyPlayed)
    }

    @Test fun skipsAlbumAndArtistRows() {
        assertNull(MusicAssistant.playOf(Json.parseToJsonElement(row.replace("\"track\"", "\"album\""))))
    }

    @Test fun nullSecondsAndPlainArtistNames() {
        val p = assertNotNull(MusicAssistant.playOf(Json.parseToJsonElement(
            """{"item_id":"x","provider":"spotify--abc","media_type":"track","name":"N","artists":["A","B"],"timestamp":100,"seconds_played":null,"fully_played":0}""")))
        assertEquals("ma:spotify--abc://track/x", p.id)
        assertEquals("A, B", p.artist)
        assertEquals(0, p.seconds)
        assertEquals(false, p.fullyPlayed)
    }

    private fun rec(id: String, at: Long) = PlayRecord(id, "t", "a", playedAt = at)

    @Test fun mergeKeepsOneCopyOfAPlayReportedByTwoClocks() {
        History.clear()
        History.addImported(listOf(rec("ma:library://track/1", 1_000_000_000_000L)))
        val added = History.mergeServer(listOf(
            rec("ma:library://track/1", 1_000_000_000_000L + 4 * 60_000),   // same play, server clock
            rec("ma:library://track/1", 1_000_000_000_000L + 2 * 3_600_000), // a later play
            rec("ma:library://track/2", 1_000_000_000_000L),                 // another song
        ))
        assertEquals(2, added)
        assertEquals(3, History.records.value.size)
        assertEquals(0, History.mergeServer(History.records.value))
    }
}
