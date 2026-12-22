package com.opentune.data.ma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the Sendspin messages land on the stream being read, without a server. */
class MaPlayerStreamTest {
    private val second = ByteArray(MaPlayback.BYTES_PER_SECOND)

    private fun drain(s: MaPlayer.Stream): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) { val n = s.read(buf, 0, buf.size, 1_000); if (n < 0) return total; total += n }
    }

    @Test fun anUnaskedStartEndsTheSongAndWhatFollowsIsDropped() {
        val p = MaPlayer("t", "Test")
        p.onStreamStart("pcm", 44_100, 2, 16)
        p.onAudio(second); p.onAudio(second)
        // The server goes on to another track by itself.
        p.onStreamStart("pcm", 44_100, 2, 16)
        p.onAudio(second)
        val s = p.streamNow()
        assertTrue(s.ended)
        assertEquals(2L * MaPlayback.BYTES_PER_SECOND, drain(s))
    }

    @Test fun aSecondStartBeforeAnyRealAudioIsNotAnEnd() {
        val p = MaPlayer("t", "Test")
        p.onStreamStart("pcm", 44_100, 2, 16)
        p.onAudio(ByteArray(400))
        p.onStreamStart("pcm", 44_100, 2, 16)
        val s = p.streamNow()
        assertTrue(!s.ended)
        p.onAudio(second)
        p.onStreamEnd()
        assertEquals(MaPlayback.BYTES_PER_SECOND.toLong(), drain(s))
    }

    @Test fun clearDropsBufferedAudioButTheStreamGoesOn() {
        val p = MaPlayer("t", "Test")
        p.onStreamStart("pcm", 44_100, 2, 16)
        p.onAudio(second)
        p.onStreamClear()
        val s = p.streamNow()
        assertTrue(!s.ended)
        p.onAudio(second); p.onAudio(second)
        p.onStreamEnd()
        assertEquals(2L * MaPlayback.BYTES_PER_SECOND, drain(s))
    }

    @Test fun theEndOfTheSongBeingReplacedDoesNotEndTheNewOne() {
        val p = MaPlayer("t", "Test")
        p.onStreamEnd()   // before the new stream has started
        assertTrue(!p.streamNow().ended)
    }

    @Test fun lostConnectionIsUnreachableAndABadFormatIsATrackProblem() {
        val p = MaPlayer("t", "Test")
        p.onStreamStart("pcm", 44_100, 2, 16)
        p.onClosed("failed")
        assertTrue(runCatching { p.streamNow().read(ByteArray(10), 0, 10, 100) }.exceptionOrNull() is MaPlayer.Unreachable)
        val q = MaPlayer("u", "Test")
        q.onStreamStart("flac", 48_000, 2, 24)
        assertTrue(runCatching { q.streamNow().read(ByteArray(10), 0, 10, 100) }.exceptionOrNull() is MaPlayer.TrackProblem)
    }
}
