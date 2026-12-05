package com.opentune.data.history

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChristmasMixTest {
    private fun at(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(y, m, d, 12, 0) }.timeInMillis

    @Test fun itIsOnlyInSeasonAroundChristmas() {
        val utc = TimeZone.getTimeZone("UTC")
        assertTrue(ChristmasMix.inSeason(at(2026, Calendar.DECEMBER, 5), utc))
        assertTrue(ChristmasMix.inSeason(at(2027, Calendar.JANUARY, 6), utc))
        assertFalse(ChristmasMix.inSeason(at(2027, Calendar.JANUARY, 7), utc))
        assertFalse(ChristmasMix.inSeason(at(2026, Calendar.NOVEMBER, 30), utc))
        assertFalse(ChristmasMix.inSeason(at(2026, Calendar.JULY, 4), utc))
    }

    @Test fun christmasSongsAreFoundByWholeWordsInTheTitleOrAlbum() {
        assertTrue(ChristmasMix.isChristmas("Last Christmas", null))
        assertTrue(ChristmasMix.isChristmas("Carol of the Bells", "Trans-Siberian Orchestra"))
        assertTrue(ChristmasMix.isChristmas("Underneath the Tree", "Kelly Clarkson's Wrapped in Red (Christmas)"))
        assertTrue(ChristmasMix.isChristmas("Santa Claus Is Comin' to Town", null))
        assertFalse(ChristmasMix.isChristmas("Caroline", "Streets"))
        assertFalse(ChristmasMix.isChristmas("Smooth", "Supernatural (Santana)"))
        assertFalse(ChristmasMix.isChristmas("Wonderwall", "(What's the Story) Morning Glory?"))
    }
}
