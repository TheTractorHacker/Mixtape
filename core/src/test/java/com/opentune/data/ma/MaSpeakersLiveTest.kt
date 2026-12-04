package com.opentune.data.ma

import com.opentune.data.Http
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Needs a Music Assistant (see MusicAssistantLiveTest). Registers this test as a player, lists it, and sends it a two-song queue. */
class MaSpeakersLiveTest {
    @Test fun listsPlayersAndPlaysAQueueOnOne() = runBlocking {
        val url = System.getenv("MA_LIVE_URL"); val token = System.getenv("MA_LIVE_TOKEN")
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        MusicAssistant.connect(url!!, token!!).getOrThrow()
        // Registering the main player makes one appear in the list (found by its name).
        val stream = MaPlayback.main.play(MusicAssistant.uriOf(MusicAssistant.tracks(search = "Tone", limit = 1).first().videoId), 0)
        stream.read(ByteArray(10), 0, 10, 10_000)
        val own = MaSpeakers.list(includeOwn = true).first { it.name.startsWith("Mixtape (") }
        assertTrue(MaSpeakers.list().none { it.id == own.id })
        val songs = MusicAssistant.tracks(search = "Tone", limit = 2)
        assertEquals(2, MaSpeakers.playOn(listOf(own.id), songs, 0, 0))
        val queued = MusicAssistant.command("player_queues/items", buildJsonObject { put("queue_id", own.id); put("limit", 10); put("offset", 0) }) as JsonArray
        assertEquals(2, queued.size)
        // The phone as a remote for it: what's playing shows up, and the controls work.
        MaRemote.start(own.id, own.name)
        var now: MaRemote.Now? = null
        for (i in 0 until 20) { kotlinx.coroutines.delay(500); now = MaRemote.now.value; if (now?.title?.isNotEmpty() == true) break }
        assertTrue("$now", now?.title?.startsWith("Tone") == true)
        assertEquals(2, now!!.total)
        MaRemote.next()
        kotlinx.coroutines.delay(1500)
        assertEquals(1, MaRemote.now.value!!.index)
        val (queue, index, _) = MaRemote.queueForPhone()!!
        assertEquals(2, queue.size); assertEquals(1, index)
        MaRemote.seek(5_000)
        MaRemote.stop()
        // Two speakers: grouped so they play together. (The second is this test's own "downloads" player.)
        MaPlayback.downloads.play(MusicAssistant.uriOf(songs[0].videoId), 0).read(ByteArray(10), 0, 10, 10_000)
        val second = MaSpeakers.list(includeOwn = true).first { it.name.startsWith("Mixtape downloads (") }
        MaSpeakers.playOn(listOf(own.id, second.id), songs, 0, 3_000)
        val grouped = MusicAssistant.command("players/get", buildJsonObject { put("player_id", second.id) }).toString()
        assertTrue(grouped, grouped.contains(own.id))
        MaSpeakers.ungroup(listOf(second.id))
        MaPlayback.stop(); MaPlayback.downloads.stop()
    }
}
