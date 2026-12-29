package com.opentune.data.ma

import com.opentune.data.ma.MaEvents.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class MaEventsTest {
    @Test fun sortsEventsByWhatTheyAreAbout() {
        assertEquals(setOf(Kind.SPEAKER), MaEvents.kindsOf("queue_updated"))
        assertEquals(setOf(Kind.SPEAKER_TIME), MaEvents.kindsOf("queue_time_updated"))
        assertEquals(setOf(Kind.FAVORITE), MaEvents.kindsOf("favorite_updated"))
        assertEquals(setOf(Kind.LIBRARY), MaEvents.kindsOf("music_sync_completed"))
        assertEquals(emptySet<Kind>(), MaEvents.kindsOf("tasks_updated"))
    }

    @Test fun asksSeldomWhileTheServerTells() {
        assertEquals(5_000L, MaRemote.pollInterval(playing = true, onScreen = true, live = true))
        assertEquals(30_000L, MaRemote.pollInterval(playing = false, onScreen = true, live = true))
        assertEquals(900L, MaRemote.pollInterval(playing = true, onScreen = true, live = false))
    }
}
