package com.opentune.desktop.mx

import com.opentune.data.ma.MaPlayer
import com.opentune.data.model.Song
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player's own logic against a stand-in server: no network, no sound card. */
class PlayerTest {
    private fun song(n: Int) = Song("ma:library://track/$n", "Song $n", "Artist", null)

    private class CountingSink : PcmSink {
        val bytes = AtomicLong()
        @Volatile var closed = false
        override fun write(buffer: ByteArray, length: Int) { bytes.addAndGet(length.toLong()) }
        override fun pause() {}
        override fun resume() {}
        override fun flush() {}
        override fun close() { closed = true }
        override fun framesPlayed() = bytes.get() / 4
    }

    /** A server whose songs are [lengthMs] long and send [sendMs] of audio (more is the next track running on). */
    private open class FakeSource(val lengthMs: Long = 3_000, val sendMs: Long = lengthMs) : SongSource {
        val opened = CopyOnWriteArrayList<Pair<String, Long>>()
        val stops = AtomicInteger()
        val played = CopyOnWriteArrayList<String>()
        @Volatile var radioPicks: List<Song> = emptyList()
        @Volatile var radioGate: CountDownLatch? = null
        @Volatile var openDelay: (Song) -> Long = { 0L }
        override fun durationMs(song: Song) = lengthMs
        override fun open(song: Song, startMs: Long, wanted: () -> Boolean): SongAudio {
            Thread.sleep(openDelay(song))
            synchronized(this) {
                if (!wanted()) throw MaPlayer.Superseded()
                opened += song.videoId to startMs
            }
            var left = (sendMs - startMs) * 176_400 / 1000
            return SongAudio { buffer, offset, length, _ ->
                if (left <= 0) -1 else { val n = minOf(length.toLong(), left).toInt(); left -= n; Thread.sleep(1); java.util.Arrays.fill(buffer, offset, offset + n, 1); n }
            }
        }
        override fun stop(wanted: () -> Boolean) { if (wanted()) stops.incrementAndGet() }
        override fun radio(seed: Song?): List<Song> { radioGate?.await(10, TimeUnit.SECONDS); return radioPicks }
        override fun played(song: Song, startedAt: Long, durationMs: Long) { played += song.videoId }
    }

    private fun waitFor(ms: Long = 10_000, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (check()) return true; Thread.sleep(10) }
        return check()
    }

    @Test fun nextOnASingleSongGoesOnIntoRadio() {
        val source = FakeSource(lengthMs = 60_000).apply { radioPicks = listOf(song(2), song(3)) }
        val player = Player(source) { CountingSink() }
        player.playQueue(listOf(song(1)), 0)
        assertTrue(waitFor { source.opened.size == 1 })
        player.next()
        assertTrue("radio song started", waitFor { source.opened.lastOrNull()?.first == song(2).videoId })
        assertEquals(song(2).videoId, player.state.value.current?.videoId)
        assertEquals(3, player.state.value.queue.size)
        player.stop()
    }

    @Test fun radioArrivingLateDoesNotReplaceASongPickedMeanwhile() {
        val gate = CountDownLatch(1)
        val source = FakeSource(lengthMs = 60_000).apply { radioPicks = listOf(song(9)); radioGate = gate }
        val player = Player(source) { CountingSink() }
        player.playQueue(listOf(song(1)), 0)
        assertTrue(waitFor { source.opened.size == 1 })
        player.next()                         // asks for radio, which hangs
        Thread.sleep(100)
        player.playQueue(listOf(song(5), song(6)), 0)   // the listener picks something else
        assertTrue(waitFor { source.opened.any { it.first == song(5).videoId } })
        gate.countDown()                      // the radio answer lands now
        Thread.sleep(300)
        assertEquals(song(5).videoId, player.state.value.current?.videoId)
        assertEquals(listOf(song(5), song(6)), player.state.value.queue)
        assertTrue(source.opened.none { it.first == song(9).videoId })
        player.stop()
    }

    @Test fun anOlderStartStillWaitingNeverTakesThePlayer() {
        val source = FakeSource(lengthMs = 60_000).apply { openDelay = { if (it.videoId == song(1).videoId) 400L else 0L } }
        val player = Player(source) { CountingSink() }
        player.playQueue(listOf(song(1)), 0)  // slow to reach the server
        Thread.sleep(50)
        player.playQueue(listOf(song(2)), 0)  // picked right after
        Thread.sleep(800)
        assertEquals(listOf(song(2).videoId), source.opened.map { it.first })
        assertEquals(song(2).videoId, player.state.value.current?.videoId)
        player.stop()
    }

    @Test fun seekStartsOnAWholeSecondAndDropsTheRest() {
        val source = FakeSource(lengthMs = 22_000)
        val sinks = CopyOnWriteArrayList<CountingSink>()
        val player = Player(source) { CountingSink().also { sinks += it } }
        player.keepGoing = false
        player.playQueue(listOf(song(1)), 0)
        assertTrue(waitFor { sinks.isNotEmpty() })
        player.seekTo(20_500)
        assertTrue(waitFor { source.opened.size == 2 })
        assertEquals(20_000L, source.opened[1].second)
        // 2 s were sent from 20 s on; the half second before 20.5 s is never played.
        assertTrue(waitFor { sinks.size == 2 && player.state.value.positionMs == 0L && !player.state.value.playing })
        assertEquals(1_500L * 176_400 / 1000, sinks[1].bytes.get())
    }

    @Test fun neverPlaysPastTheSongsLength() {
        val source = FakeSource(lengthMs = 2_000, sendMs = 8_000)
        val sinks = CopyOnWriteArrayList<CountingSink>()
        val player = Player(source) { CountingSink().also { sinks += it } }
        player.keepGoing = false
        player.playQueue(listOf(song(1)), 0)
        assertTrue(waitFor { sinks.isNotEmpty() && !player.state.value.playing })
        val played = sinks[0].bytes.get()
        assertTrue("played $played", played <= (2_000L + 1_500) * 176_400 / 1000)
        assertTrue(played >= 2_000L * 176_400 / 1000)
        assertTrue("the server was told to stop", source.stops.get() >= 1)
    }

    @Test fun theEndOfTheQueueStopsTheServerAndPlayStartsAgain() {
        val source = FakeSource(lengthMs = 500)
        val player = Player(source) { CountingSink() }
        player.keepGoing = false
        player.playQueue(listOf(song(1), song(2)), 0)
        assertTrue(waitFor { source.opened.size == 2 && !player.state.value.playing })
        assertTrue(waitFor { source.stops.get() >= 1 })
        assertEquals(listOf(song(1).videoId, song(2).videoId), source.played.toList())
        player.toggle()
        assertTrue("play after the end starts the song again", waitFor { source.opened.size == 3 })
        player.stop()
    }

    @Test fun aStreamEndingEarlyCarriesOnFromWhereItStopped() {
        val source = object : FakeSource(lengthMs = 20_000) {
            override fun open(song: Song, startMs: Long, wanted: () -> Boolean): SongAudio {
                opened += song.videoId to startMs
                // The first stream drops after 2 s; the next runs to the end.
                var left = (if (opened.size == 1) 2_000L else 20_000L - startMs) * 176_400 / 1000
                return SongAudio { buffer, offset, length, _ -> if (left <= 0) -1 else { val n = minOf(length.toLong(), left).toInt(); left -= n; n } }
            }
        }
        val player = Player(source) { CountingSink() }
        player.keepGoing = false
        player.playQueue(listOf(song(1)), 0)
        assertTrue(waitFor { source.opened.size >= 2 })
        assertEquals(2_000L, source.opened[1].second)
        player.stop()
    }
}
