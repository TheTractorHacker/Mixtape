package com.opentune.playback

import androidx.media3.datasource.DataSpec
import com.opentune.data.Http
import com.opentune.data.ma.MaPlayback
import com.opentune.data.ma.MusicAssistant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs only against a real server (see MusicAssistantLiveTest). Plays the first library track through the data source. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class MaPlaybackLiveTest {
    private val url = System.getenv("MA_LIVE_URL")
    private val token = System.getenv("MA_LIVE_TOKEN")

    private fun readAll(source: MaStreamDataSource, limit: Long): Long {
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (total < limit) {
            val n = source.read(buf, 0, buf.size)
            if (n < 0) break
            total += n
        }
        return total
    }

    @Test fun playsATrackFromStartAndFromAnOffset() {
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        val song = runBlocking { MusicAssistant.tracks(limit = 1) }.first()
        val uri = maTrackUri(song.videoId)
        assertEquals(song.videoId, maSongIdOf(uri))

        val whole = MaStreamDataSource()
        val length = whole.open(DataSpec(uri))
        assertTrue("length $length", length > 44 + 1_000_000)
        val got = readAll(whole, Long.MAX_VALUE)
        whole.close()
        // The track runs to its end: within a second of the length the header promised.
        assertTrue("got $got of $length", kotlin.math.abs(length - got) < 176_400)

        // Reopened from 10 seconds in, the source supplies the rest of the track.
        val seeked = MaStreamDataSource()
        val offset = 44L + 10 * 176_400
        val remaining = seeked.open(DataSpec(uri, offset, androidx.media3.common.C.LENGTH_UNSET.toLong()))
        assertEquals(length - offset, remaining)
        val tail = readAll(seeked, Long.MAX_VALUE)
        seeked.close()
        assertTrue("tail $tail of $remaining", kotlin.math.abs(remaining - tail) < 176_400)
        MaPlayback.stop()
    }

    /** The skip: the server's audio stops partway through (a dropped connection, a stream that ends early) and the song must carry on, not end. */
    @Test fun aStreamCutOffMidSongResumesWhereItStopped() {
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        val song = runBlocking { MusicAssistant.tracks(limit = 1) }.first()
        val source = MaStreamDataSource()
        val length = source.open(DataSpec(maTrackUri(song.videoId)))
        val pcm = java.io.ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        fun take(limit: Long) { var t = 0L; while (t < limit) { val n = source.read(buf, 0, buf.size); if (n < 0) break; pcm.write(buf, 0, n); t += n } }
        take(4L * 176_400 + 12_345)   // an odd number of bytes in, not on a second or a sample
        MaPlayback.stop()   // the server stops sending: what a drop looks like from here
        take(Long.MAX_VALUE)
        source.close()
        val got = pcm.size().toLong()
        // The test file is a steady tone, so no sample may be far from the one before it: a repeated or missing
        // stretch at the join would jump. (The first 4 seconds after the header are checked along with the rest.)
        val b = java.nio.ByteBuffer.wrap(pcm.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var biggest = 0; var prev = 0
        b.position(44 + 2 * 44_100 * 4)   // skip the encoder's start-up
        while (b.remaining() >= 4 && b.position() < b.limit() - 3 * 176_400) {
            val l = b.getShort().toInt(); b.getShort()
            biggest = maxOf(biggest, kotlin.math.abs(l - prev)); prev = l
        }
        assertTrue("a jump of $biggest between two samples: audio was repeated or lost at the join", biggest < 1_500)
        assertTrue("got $got of $length: the song ended ${(length - got) / 176_400.0}s early", kotlin.math.abs(length - got) < 176_400)
        MaPlayback.stop()
    }

    @Test fun aSongPlayedOnceReplaysFromThePhoneWithTheServerGone() {
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        val song = runBlocking { MusicAssistant.tracks(limit = 1) }.first()
        val uri = maTrackUri(song.videoId)
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = java.io.File(context.cacheDir, "audio-test-${System.nanoTime()}")
        val cache = androidx.media3.datasource.cache.SimpleCache(dir, androidx.media3.datasource.cache.NoOpCacheEvictor(), androidx.media3.database.StandaloneDatabaseProvider(context))
        val factory = androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(MaStreamDataSource.Factory())
            .setCacheKeyFactory { spec -> maSongIdOf(spec.uri) ?: spec.uri.toString() }
        fun readWhole(): Pair<Long, Long> {
            val source = factory.createDataSource()
            val length = source.open(DataSpec(uri))
            val buf = ByteArray(32 * 1024); var total = 0L
            while (true) { val n = source.read(buf, 0, buf.size); if (n < 0) break; total += n }
            source.close()
            return length to total
        }
        val (length, first) = readWhole()
        assertTrue("first $first of $length", first == length)
        MaPlayback.stop()
        // The server is gone: a second play can only come from the cache.
        MusicAssistant.disconnect()
        val (length2, second) = readWhole()
        assertEquals(length, length2)
        assertEquals(first, second)
        cache.release()
    }
}
