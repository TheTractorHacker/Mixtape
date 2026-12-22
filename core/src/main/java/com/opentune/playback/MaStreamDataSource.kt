package com.opentune.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.opentune.data.ma.MaPlayback
import com.opentune.data.ma.MaPlayer
import com.opentune.data.ma.MusicAssistant
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** `mixtape-ma://track/<ma uri, url-encoded>.wav` */
const val MA_SCHEME = "mixtape-ma"

fun maTrackUri(songId: String): Uri =
    Uri.Builder().scheme(MA_SCHEME).authority("track").appendPath(MusicAssistant.uriOf(songId)).build()

fun maSongIdOf(uri: Uri): String? =
    if (uri.scheme == MA_SCHEME) MusicAssistant.PREFIX + uri.path.orEmpty().removePrefix("/") else null

/**
 * A Music Assistant track as a WAV stream: a 44-byte header, then the PCM audio
 * the server sends to this device ([MaPlayback]). The header declares the
 * track's full length, so the player can seek; a seek reopens the source at the
 * new position, and the server restarts the stream from there.
 */
@OptIn(UnstableApi::class)
class MaStreamDataSource(private val onDamaged: (String) -> Unit = {}) : BaseDataSource(/* isNetwork = */ true) {
    private var uri: Uri? = null
    private var header: ByteArray = ByteArray(0)
    private var headerAt = 0
    private var stream: MaPlayer.Stream? = null
    /** The server player this source streams from: one per open song, see [MaPlayback.acquire]. */
    private var player: MaPlayer? = null

    /** Bytes still owed to reach the length declared at open. */
    private var owed = 0L
    private var mediaUri = ""
    private var totalBytes = 0L
    private var resumes = 0
    /** Whether what was read was patched (restarted, padded, replaced): such a copy mustn't be kept to replay. */
    private var damaged = false
    private var songId = ""
    /** Bytes of the restarted stream to throw away: it restarts on a whole sample, the player may have stopped between two. */
    private var discard = 0

    override fun open(dataSpec: DataSpec): Long {
        val songId = maSongIdOf(dataSpec.uri) ?: throw IOException("Not a Music Assistant track")
        uri = dataSpec.uri
        this.songId = songId
        transferInitializing(dataSpec)
        val mediaUri = MusicAssistant.uriOf(songId)
        // The first thing asked of the server, so an outage usually shows here: it has to say so, or playback skips on.
        val durationMs = try { durationOf(songId) } catch (e: Exception) { throw unreachable(e) }
        val dataBytes = (durationMs * MaPlayback.BYTES_PER_SECOND / 1000).coerceAtLeast(0) and 3L.inv()
        header = wavHeader(dataBytes)
        val total = header.size + dataBytes
        val position = dataSpec.position.coerceAtLeast(0)
        if (position > total) throw IOException("Seek past the end of the track")
        headerAt = minOf(position, header.size.toLong()).toInt()
        val pcmFrom = (position - header.size).coerceAtLeast(0) and 3L.inv()
        // The server starts on a whole second: start at the second the position falls in and throw away the part
        // of it before the position, so the audio is where the player thinks it is.
        val (startMs, skip) = wholeSecondStart(pcmFrom)
        val p = player ?: MaPlayback.acquire().also { player = it }
        try { stream = p.play(mediaUri, startMs) } catch (e: Exception) { giveBack(); throw unreachable(e) }
        this.mediaUri = mediaUri; totalBytes = total; resumes = 0; discard = skip
        owed = total - position
        transferStarted(dataSpec)
        return total - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (headerAt < header.size) {
            val n = minOf(length, header.size - headerAt)
            System.arraycopy(header, headerAt, buffer, offset, n)
            headerAt += n
            bytesTransferred(n)
            owed -= n
            return n
        }
        val n = readStream(buffer, offset, length)
        if (n < 0) {
            // The server's audio can end a few thousand bytes short of the length it was declared to have;
            // a second at most is made up with silence so the cache holds the whole track, not all but its tail.
            if (owed in 1..MAX_PAD_BYTES) {
                val pad = minOf(length.toLong(), owed).toInt()
                java.util.Arrays.fill(buffer, offset, offset + pad, 0)
                owed -= pad
                damaged = true
                bytesTransferred(pad)
                return pad
            }
            return C.RESULT_END_OF_INPUT
        }
        owed -= n
        bytesTransferred(n)
        return n
    }

    /**
     * Audio from the server. If it stops partway through the song (the connection dropped, the stream ended
     * early, nothing arrived for too long) the stream is reopened at the byte where it stopped and the song
     * goes on, rather than ending there and the player moving on to the next one.
     */
    private fun readStream(buffer: ByteArray, offset: Int, length: Int): Int {
        while (true) {
            val s = stream ?: return -1
            val n = try { s.read(buffer, offset, length, READ_TIMEOUT_MS) } catch (e: IOException) {
                // Replaced by another song: asking for this one back would cut that one off in turn.
                if (e is MaPlayer.Superseded || !resume()) { damaged = true; throw unreachable(e) }
                continue
            }
            if (n < 0) {
                if (owed > RESUME_IF_SHORT_BY_BYTES && resume()) continue
                // Ended short of its length (the server went on to another track, or stopped): not a whole copy to keep.
                if (owed > MAX_PAD_BYTES) damaged = true
                return -1
            }
            if (discard > 0) {
                val d = minOf(discard, n)
                discard -= d
                if (d == n) continue
                System.arraycopy(buffer, offset + d, buffer, offset, n - d)
                return n - d
            }
            return n
        }
    }

    /** Asks the server to play the track again from where this source has got to. False once it has tried enough. */
    private fun resume(): Boolean {
        if (resumes >= MAX_RESUMES) return false
        resumes++
        damaged = true
        val delivered = (totalBytes - owed - header.size).coerceAtLeast(0)
        // The server restarts on a whole second, so start at the second the player had reached and throw
        // away what it had already been given of it; nothing is played twice or left out.
        val (startMs, skip) = wholeSecondStart(delivered)
        return try {
            stream = (player ?: return false).play(mediaUri, startMs)
            discard = skip
            true
        } catch (e: IOException) { false }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (stream != null) { stream = null; transferEnded() }
        giveBack()
        if (damaged && songId.isNotEmpty()) { damaged = false; onDamaged(songId) }
        uri = null
    }

    /**
     * What a failure is to the player: a song replaced or a track the server can't play is passed on as it is;
     * anything else is the server out of reach, said so plainly, which the service stops on rather than skipping.
     */
    private fun unreachable(e: Exception): Exception = if (isConnectionFailure(e)) MaPlayer.Unreachable(UNREACHABLE_MESSAGE, e) else e

    private fun giveBack() { player?.let(MaPlayback::release); player = null }

    private fun durationOf(songId: String): Long = runBlocking { MusicAssistant.durationMs(songId) }

    private fun wavHeader(dataBytes: Long): ByteArray = wavHeaderFor(dataBytes)

    class Factory(private val onDamaged: (String) -> Unit = {}) : androidx.media3.datasource.DataSource.Factory {
        override fun createDataSource() = MaStreamDataSource(onDamaged)
    }

    private companion object {
        const val UNREACHABLE_MESSAGE = "Can't reach your Music Assistant server. Press play to try again."
        const val READ_TIMEOUT_MS = 20_000L
        const val MAX_PAD_BYTES = 176_400L
        /** An end this far short of the declared length is a drop, not the real end of the track. */
        const val RESUME_IF_SHORT_BY_BYTES = 3 * 176_400L
        const val MAX_RESUMES = 3
    }
}

/**
 * Where to ask the server to start for audio from byte [pcmBytes] of a track, given that it only starts on a whole
 * second: that second, in ms, and how many bytes of it to throw away first (whole 16-bit stereo frames).
 */
fun wholeSecondStart(pcmBytes: Long): Pair<Long, Int> {
    val at = pcmBytes.coerceAtLeast(0) and 3L.inv()
    val second = at / MaPlayback.BYTES_PER_SECOND
    return second * 1000 to (at - second * MaPlayback.BYTES_PER_SECOND).toInt()
}

/**
 * Whether [e] means the Music Assistant server couldn't be reached or stopped answering (rather than refusing or
 * failing this one track): the song is fine and playback should wait for the server, not skip on.
 */
fun isConnectionFailure(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(8).any {
    it is MaPlayer.Unreachable || it is java.net.SocketException || it is java.net.UnknownHostException ||
        it is java.io.InterruptedIOException || it is javax.net.ssl.SSLException ||
        (it is IOException && it.message.orEmpty().let { m -> m.startsWith("Couldn't register with Music Assistant") || m.startsWith("No Music Assistant server connected") })
} && generateSequence(e) { it.cause }.take(8).none { it is MaPlayer.TrackProblem || it is MaPlayer.Superseded }

/** The 44-byte header of a 44.1 kHz, 16-bit stereo PCM WAV holding [dataBytes] of audio. */
fun wavHeaderFor(dataBytes: Long): ByteArray {
    val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()); b.putInt((36 + dataBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()); b.put("WAVE".toByteArray())
    b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(2); b.putInt(44_100); b.putInt(MaPlayback.BYTES_PER_SECOND); b.putShort(4); b.putShort(16)
    b.put("data".toByteArray()); b.putInt(dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    return b.array()
}
