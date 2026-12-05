package com.opentune.data.ma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchSpellTest {
    private val vocab = SearchSpell.Vocabulary(listOf("Lil Peep", "Zach Bryan", "Beyoncé", "Arctic Monkeys", "Natalie Jane", "Come Over When You're Sober, Pt. 1", "Downtown"))

    @Test fun aMisspeltWordIsReplacedByTheOneTheLibraryHas() {
        assertEquals("lil peep", SearchSpell.correct("lil pepp", vocab))
        assertEquals("zach bryan", SearchSpell.correct("zack bryan", vocab))
        assertEquals("arctic monkeys", SearchSpell.correct("artic monkies", vocab))
        assertEquals("downtown", SearchSpell.correct("downtwn", vocab))
    }

    @Test fun accentsAndCaseDoNotMatter() {
        assertEquals("beyonce", SearchSpell.correct("BEYONSE", vocab))
        assertNull(SearchSpell.correct("Beyonce", vocab))
    }

    @Test fun wordsThatAreRightOrNothingLikeAnythingAreLeftAlone() {
        assertNull(SearchSpell.correct("lil peep", vocab))
        assertNull(SearchSpell.correct("qwertyuiop", vocab))
        assertNull(SearchSpell.correct("", vocab))
        // Short words aren't guessed at.
        assertNull(SearchSpell.correct("zzz", vocab))
    }

    @Test fun distanceCountsASwapAsOneEdit() {
        assertEquals(1, SearchSpell.distance("teh", "the"))
        assertEquals(2, SearchSpell.distance("kitten", "sitten") + 1)
        assertEquals(3, SearchSpell.distance("kitten", "sitting"))
    }
}
