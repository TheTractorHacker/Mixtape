package com.opentune.data.ma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaRemoteTest {
    @Test fun findsTheQueueRowBySongNearestTheTappedOne() {
        val ids = listOf("a", null, "b", "c", "b")
        // The phone's copy left out the unreadable row, so its row 1 ("b") is the speaker's 2.
        assertEquals(2, MaRemote.queueIndexFor(ids, "b", 1))
        assertEquals(4, MaRemote.queueIndexFor(ids, "b", 4))
        assertEquals(3, MaRemote.queueIndexFor(ids, "c", 2))
        assertNull(MaRemote.queueIndexFor(ids, "z", 0))
    }

    @Test fun pollsSlowlyWhenPausedOrOutOfSight() {
        val fast = MaRemote.pollInterval(playing = true, onScreen = true)
        assertTrue(fast < 2_000)
        assertTrue(MaRemote.pollInterval(playing = false, onScreen = true) >= 5_000)
        assertTrue(MaRemote.pollInterval(playing = true, onScreen = false) >= 5_000)
        assertTrue(MaRemote.pollInterval(playing = false, onScreen = false) >= MaRemote.pollInterval(playing = false, onScreen = true))
    }
}
