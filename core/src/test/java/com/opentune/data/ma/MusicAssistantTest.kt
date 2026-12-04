package com.opentune.data.ma

import com.opentune.data.model.BrowseType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAssistantTest {
    private fun sample(name: String) = Json.parseToJsonElement(javaClass.getResource("/ma/$name")!!.readText())

    @Test fun songsKeepTheMaUriAsTheirId() {
        val s = MusicAssistant.song((sample("tracks.json") as JsonArray)[0])
        assertEquals("ma:library://track/1", s.videoId)
        assertEquals("Tone 1", s.title)
        assertEquals("Test Artist", s.artist)
        assertEquals("ma:library://album/1", s.albumId)
        assertEquals("Test Album", s.albumName)
        assertEquals("0:30", s.durationText)
        assertTrue(MusicAssistant.isMa(s.videoId))
    }

    @Test fun albumsBecomeBrowseItems() {
        val a = MusicAssistant.browse((sample("albums.json") as JsonArray)[0], BrowseType.ALBUM)
        assertEquals("ma:library://album/1", a.browseId)
        assertEquals("Test Album", a.title)
        assertEquals(BrowseType.ALBUM, MusicAssistant.browseType(a.browseId))
    }

    @Test fun recommendationFoldersBecomeShelves() {
        val shelves = MusicAssistant.shelvesFrom(sample("recommendations.json"))
        // Folders with nothing in them are left out of Home.
        assertTrue(shelves.all { it.items.isNotEmpty() })
    }

    @Test fun uriParsing() {
        val u = MusicAssistant.parseUri("ma:spotify--abc://track/4uLU6hMCjMI75M1A2tKUQC")!!
        assertEquals("spotify--abc", u.provider)
        assertEquals("track", u.type)
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", u.itemId)
        assertNull(MusicAssistant.parseUri("subsonic:123"))
        assertNotNull(MusicAssistant.parseUri("library://album/1"))
    }

    @Test fun addressesGetSchemeCandidates() {
        assertEquals(listOf("https://10.0.0.4:8095", "http://10.0.0.4:8095"), MusicAssistant.baseUrls("10.0.0.4:8095/"))
        assertEquals(listOf("http://10.0.0.4:8095"), MusicAssistant.baseUrls("http://10.0.0.4:8095"))
    }

    @Test fun coverRefsCarryNoHost() {
        assertEquals("ma://image/abc", MusicAssistant.coverRef("abc"))
        assertNull(MusicAssistant.coverRef(""))
        MusicAssistant.disconnect()
        // With no server connected there is no URL to hand out.
        assertNull(MusicAssistant.resolveCover("ma://image/abc"))
        assertEquals("https://x/y.jpg", MusicAssistant.resolveCover("https://x/y.jpg"))
    }
}
