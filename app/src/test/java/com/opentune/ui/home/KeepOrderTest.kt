package com.opentune.ui.home

import com.opentune.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class KeepOrderTest {
    private fun songs(vararg ids: String) = ids.map { Song(videoId = it, title = it, artist = it, thumbnailUrl = null) }

    @Test fun aSongPlayedAgainStaysWhereItWas() {
        assertEquals(songs("a", "b", "c"), keepOrder(songs("a", "b", "c"), songs("c", "a", "b")))
    }

    @Test fun aSongSinceHiddenGoesAndNewOnesWaitForTheNextOpening() {
        assertEquals(songs("a", "c"), keepOrder(songs("a", "b", "c"), songs("d", "c", "a")))
    }

    @Test fun anEmptyListFillsOnceThereIsSomething() {
        assertEquals(songs("a"), keepOrder(emptyList(), songs("a")))
    }
}
