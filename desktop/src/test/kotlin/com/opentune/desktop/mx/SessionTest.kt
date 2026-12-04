package com.opentune.desktop.mx

import com.opentune.data.model.Song
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {
    private class Silent : PcmSink {
        override fun write(buffer: ByteArray, length: Int) {}
        override fun pause() {}
        override fun resume() {}
        override fun flush() {}
        override fun close() {}
        override fun framesPlayed() = 0L
    }

    private fun songs(n: Int) = (0 until n).map { Song("library://track/$it", "Song $it", "Artist", "ma://image/$it") }

    @Test fun `a saved session comes back paused at the same spot`() {
        Session.home = android.content.Context(Files.createTempDirectory("mixtape-session").toFile())
        val a = Player { Silent() }
        a.restore(songs(10), 4, 61_000, 200_000)
        Session.save(a.state.value)

        val b = Player { Silent() }
        Session.restoreInto(b)
        val s = b.state.value
        assertEquals(10, s.queue.size)
        assertEquals("Song 4", s.current?.title)
        assertEquals(61_000, s.positionMs)
        assertEquals(200_000, s.durationMs)
        assertFalse("restoring must not start playing", s.playing)
    }

    @Test fun `a long queue is trimmed around the current song`() {
        Session.home = android.content.Context(Files.createTempDirectory("mixtape-session").toFile())
        val a = Player { Silent() }
        a.restore(songs(1000), 500, 0, 1000)
        Session.save(a.state.value)
        val b = Player { Silent() }
        Session.restoreInto(b)
        assertTrue(b.state.value.queue.size <= 201)
        assertEquals("Song 500", b.state.value.current?.title)
    }

    @Test fun `nothing saved means nothing restored`() {
        Session.home = android.content.Context(Files.createTempDirectory("mixtape-session").toFile())
        val b = Player { Silent() }
        Session.restoreInto(b)
        assertTrue(b.state.value.queue.isEmpty())
    }
}
