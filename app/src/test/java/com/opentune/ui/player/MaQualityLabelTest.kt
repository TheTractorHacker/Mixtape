package com.opentune.ui.player

import com.opentune.data.NerdStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaQualityLabelTest {
    @Test fun aFlacFileIsLosslessAndNamesItsRealSignal() {
        val s = NerdStats.Source("Music Assistant · FLAC", 24, 96_000, 4608, mediaId = "ma:x")
        assertTrue(isHighestQuality(s, null))
        assertEquals("Lossless · FLAC 24-bit/96 kHz", qualityStatusLabel(s, null, false))
    }

    @Test fun anMp3IsNotLosslessEvenThoughItArrivesAsPcm() {
        val s = NerdStats.Source("Music Assistant · MP3", 16, 44_100, 320, mediaId = "ma:y")
        // The player sees 16-bit/44.1 kHz PCM (1411 kbps), which must not make it look lossless.
        val pcm = com.opentune.playback.AudioFormatInfo("RAW", 1411, 44_100, 2, 16, mime = "audio/raw")
        assertFalse(isHighestQuality(s, pcm))
        assertEquals("High quality · MP3 · 320 kbps", qualityStatusLabel(s, pcm, false))
    }

    @Test fun beforeTheFileIsKnownItJustNamesTheSource() {
        assertEquals("Music Assistant", qualityStatusLabel(NerdStats.Source("Music Assistant", mediaId = "ma:z"), null, false))
    }
}
