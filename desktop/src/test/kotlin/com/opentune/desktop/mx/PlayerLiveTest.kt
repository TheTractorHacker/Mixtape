package com.opentune.desktop.mx

import com.opentune.data.Http
import com.opentune.data.ma.MusicAssistant
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Counts the audio instead of playing it. Runs only against a real server (MA_LIVE_URL, MA_LIVE_TOKEN). */
class PlayerLiveTest {
    private class CountingSink : PcmSink {
        val bytes = AtomicLong()
        @Volatile var closed = false
        override fun write(buffer: ByteArray, length: Int) { bytes.addAndGet(length.toLong()); Thread.sleep(2) }
        override fun pause() {}
        override fun resume() {}
        override fun flush() {}
        override fun close() { closed = true }
        override fun framesPlayed() = bytes.get() / 4
    }

    private fun waitFor(ms: Long, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (check()) return true; Thread.sleep(100) }
        return check()
    }

    @Test fun playsSeeksAndAdvances() {
        val url = System.getenv("MA_LIVE_URL"); val token = System.getenv("MA_LIVE_TOKEN")
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        val songs = runBlocking { MusicAssistant.tracks(limit = 2) }
        assertTrue(songs.size >= 2)
        val sinks = mutableListOf<CountingSink>()
        val player = Player { CountingSink().also { sinks += it } }
        player.playQueue(songs, 0)
        assertTrue("audio never started", waitFor(60_000) { sinks.isNotEmpty() && sinks[0].bytes.get() > 400_000 })
        assertTrue(player.state.value.playing)
        assertTrue("duration ${player.state.value.durationMs}", player.state.value.durationMs > 10_000)
        assertTrue("position moves", waitFor(10_000) { player.state.value.positionMs > 500 })
        val before = sinks.size
        player.seekTo(20_000)
        assertTrue("seek started a new stream", waitFor(60_000) { sinks.size > before && sinks.last().bytes.get() > 200_000 })
        assertTrue("position after seek ${player.state.value.positionMs}", player.state.value.positionMs >= 19_000)
        player.next()
        assertEquals(1, player.state.value.index)
        assertTrue("second song plays", waitFor(60_000) { sinks.last().bytes.get() > 200_000 && player.state.value.current?.videoId == songs[1].videoId })
        player.toggle()
        assertTrue(!player.state.value.playing)
        player.stop()
        com.opentune.data.ma.MaPlayback.release()
    }
}
