package com.opentune.data.reco

import com.opentune.data.ma.MaDiscover
import com.opentune.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TunePicksTest {
    @Test fun adventureNamesTheNearestChoice() {
        assertEquals("Mostly mine", TunePicks.adventureLabel(10))
        assertEquals("A good mix", TunePicks.adventureLabel(50))
        assertEquals("Mostly new", TunePicks.adventureLabel(90))
    }

    @Test fun toggleAddsAndRemovesIgnoringCase() {
        assertEquals(listOf("Khruangbin"), TunePicks.toggle(emptyList(), "Khruangbin"))
        assertEquals(emptyList<String>(), TunePicks.toggle(listOf("Khruangbin"), "khruangbin"))
    }

    @Test fun chosenArtistsShowEvenWhenTheListLacksThem() {
        val out = TunePicks.withChosen(listOf(TunePicks.Pick("A", null)), listOf("a", "B"))
        assertEquals(listOf("B", "A"), out.map { it.name })
    }

    @Test fun theLibrarysGenresAreOfferedAndTheBuiltInListOnlyWithoutThem() {
        assertEquals(listOf("Punjabi", "Rock"), TunePicks.genreList(listOf(" Punjabi ", "", "Rock", "rock")))
        assertEquals(TunePicks.GENRES, TunePicks.genreList(emptyList()))
    }

    @Test fun aChosenGenreTheLibraryLacksStaysOnOffer() {
        assertEquals(listOf("Lofi", "Rock"), TunePicks.withChosenGenres(listOf("Rock"), listOf("rock", "Lofi")))
    }

    @Test fun doneCountsArtistsAndGenresButNotSkippedArtists() {
        val profile = DiscoveryTaste.Profile(loved = listOf("A"), genres = listOf("Rock", "Pop"), avoid = listOf("B"))
        assertEquals(3, TunePicks.pickCount(profile))
    }

    @Test fun mixSpreadsNewThroughTheList() {
        fun s(id: String) = Song(videoId = id, title = id, artist = id, thumbnailUrl = null)
        val out = MaDiscover.mix(listOf(s("n1"), s("n2")), (1..6).map { s("f$it") }, 8).map { it.videoId }
        assertEquals(8, out.size)
        assertTrue(out.indexOf("n1") in 1..5 && out.indexOf("n2") > out.indexOf("n1"))
        assertEquals(listOf("f1", "f2"), MaDiscover.mix(emptyList(), listOf(s("f1"), s("f2"), s("f3")), 2).map { it.videoId })
    }
}
