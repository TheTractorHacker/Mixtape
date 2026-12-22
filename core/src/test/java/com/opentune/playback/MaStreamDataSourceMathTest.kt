package com.opentune.playback

import com.opentune.data.ma.MaPlayback
import com.opentune.data.ma.MaPlayer
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaStreamDataSourceMathTest {
    private val bps = MaPlayback.BYTES_PER_SECOND.toLong()

    @Test fun startsOnTheWholeSecondAndDropsTheRest() {
        assertEquals(0L to 0, wholeSecondStart(0))
        assertEquals(20_000L to 0, wholeSecondStart(20 * bps))
        // 20.5 s in: the server starts at 20 s, and half a second of it is thrown away.
        assertEquals(20_000L to (bps / 2).toInt(), wholeSecondStart(20 * bps + bps / 2))
        // Never part of a frame.
        assertEquals(0, wholeSecondStart(3 * bps + 7).second % 4)
        assertEquals(0L to 0, wholeSecondStart(-5))
    }

    @Test fun tellsAServerOutOfReachFromATrackProblem() {
        assertTrue(isConnectionFailure(MaPlayer.Unreachable("Lost the connection to Music Assistant")))
        assertTrue(isConnectionFailure(IOException("x", java.net.ConnectException("refused"))))
        assertTrue(isConnectionFailure(java.net.SocketTimeoutException("timeout")))
        assertTrue(isConnectionFailure(IOException("Couldn't register with Music Assistant: closed")))
        assertFalse(isConnectionFailure(MaPlayer.TrackProblem("Music Assistant didn't start the stream")))
        assertFalse(isConnectionFailure(MaPlayer.Superseded()))
        assertFalse(isConnectionFailure(IOException("Music Assistant answered 500")))
    }
}
