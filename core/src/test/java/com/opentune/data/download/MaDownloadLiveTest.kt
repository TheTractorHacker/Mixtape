package com.opentune.data.download

import com.opentune.data.Http
import com.opentune.data.ma.MusicAssistant
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs only against a real server (see MusicAssistantLiveTest): saves the first library track as a WAV. */
class MaDownloadLiveTest {
    @Test fun savesATrackAsAWavFile() {
        val url = System.getenv("MA_LIVE_URL"); val token = System.getenv("MA_LIVE_TOKEN")
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        val song = runBlocking { MusicAssistant.tracks(search = "Tone", limit = 1) }.first()
        val file = File.createTempFile("mixtape-dl", ".wav")
        try {
            var last = 0f
            runBlocking { MaDownloads.save(song.videoId, file) { last = it } }
            val bytes = file.readBytes()
            assertEquals("RIFF", String(bytes, 0, 4)); assertEquals("WAVE", String(bytes, 8, 4))
            val data = java.nio.ByteBuffer.wrap(bytes, 40, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
            assertEquals(bytes.size - 44, data)
            // 30 seconds of 44.1 kHz stereo 16-bit, give or take the last chunk.
            assertTrue("size ${bytes.size}", kotlin.math.abs(bytes.size - 44 - 30 * 176_400) < 176_400)
            assertTrue(last > 0.9f)
        } finally { file.delete() }
    }
}
