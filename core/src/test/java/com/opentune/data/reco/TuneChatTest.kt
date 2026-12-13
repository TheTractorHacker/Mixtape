package com.opentune.data.reco

import com.opentune.data.ma.MaDiscover
import com.opentune.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TuneChatTest {
    @Before fun fresh() { DiscoveryTaste.reset() }

    @Test fun questionsFillTheProfile() {
        val c = TuneChat()
        c.say(TuneChat.MOSTLY_NEW)
        assertEquals(80, DiscoveryTaste.profile.value.adventure)
        c.say("Jazz"); c.say("Folk"); c.say(TuneChat.THATS_ALL)
        c.say("Khruangbin and Tom Misch")
        c.say("Nickelback, Country")
        val p = DiscoveryTaste.profile.value
        assertEquals(listOf("Jazz", "Folk"), p.genres)
        assertEquals(listOf("Khruangbin", "Tom Misch"), p.loved)
        assertEquals(listOf("Nickelback", "Country"), p.avoid)
        assertTrue(p.tuned)
        assertEquals(TuneChat.Step.FREE, c.step.value)
    }

    @Test fun plainRequestsAfterwards() {
        val c = TuneChat()
        c.say(TuneChat.A_MIX); c.say(TuneChat.THATS_ALL); c.say(TuneChat.SKIP); c.say(TuneChat.NOBODY)
        c.say("more jazz")
        assertEquals(listOf("jazz"), DiscoveryTaste.profile.value.genres.map { it.lowercase() })
        c.say("no Drake")
        assertEquals(listOf("drake"), DiscoveryTaste.profile.value.avoid.map { it.lowercase() })
        c.say("surprise me")
        assertEquals(70, DiscoveryTaste.profile.value.adventure)
        c.say("less new music")
        assertEquals(50, DiscoveryTaste.profile.value.adventure)
        c.say("start over")
        assertEquals(DiscoveryTaste.Profile(), DiscoveryTaste.profile.value)
        assertEquals(TuneChat.Step.ADVENTURE, c.step.value)
    }

    @Test fun mixSpreadsNewThroughTheList() {
        fun s(id: String) = Song(videoId = id, title = id, artist = id, thumbnailUrl = null)
        val out = MaDiscover.mix(listOf(s("n1"), s("n2")), (1..6).map { s("f$it") }, 8).map { it.videoId }
        assertEquals(8, out.size)
        assertTrue(out.indexOf("n1") in 1..5 && out.indexOf("n2") > out.indexOf("n1"))
        assertEquals(listOf("f1", "f2"), MaDiscover.mix(emptyList(), listOf(s("f1"), s("f2"), s("f3")), 2).map { it.videoId })
    }
}
