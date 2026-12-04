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
class MaStreamDataSource : BaseDataSource(/* isNetwork = */ true) {
    private var uri: Uri? = null
    private var header: ByteArray = ByteArray(0)
    private var headerAt = 0
    private var stream: MaPlayer.Stream? = null

    /** Bytes still owed to reach the length declared at open. */
    private var owed = 0L

    override fun open(dataSpec: DataSpec): Long {
        val songId = maSongIdOf(dataSpec.uri) ?: throw IOException("Not a Music Assistant track")
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val mediaUri = MusicAssistant.uriOf(songId)
        val durationMs = durationOf(songId)
        val dataBytes = (durationMs * MaPlayback.BYTES_PER_SECOND / 1000).coerceAtLeast(0) and 3L.inv()
        header = wavHeader(dataBytes)
        val total = header.size + dataBytes
        val position = dataSpec.position.coerceAtLeast(0)
        if (position > total) throw IOException("Seek past the end of the track")
        headerAt = minOf(position, header.size.toLong()).toInt()
        val pcmFrom = (position - header.size).coerceAtLeast(0) and 3L.inv()
        val startMs = pcmFrom * 1000 / MaPlayback.BYTES_PER_SECOND
        stream = MaPlayback.play(mediaUri, startMs)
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
        val n = stream?.read(buffer, offset, length, READ_TIMEOUT_MS) ?: return C.RESULT_END_OF_INPUT
        if (n < 0) {
            // The server's audio can end a few thousand bytes short of the length it was declared to have;
            // a second at most is made up with silence so the cache holds the whole track, not all but its tail.
            if (owed in 1..MAX_PAD_BYTES) {
                val pad = minOf(length.toLong(), owed).toInt()
                java.util.Arrays.fill(buffer, offset, offset + pad, 0)
                owed -= pad
                bytesTransferred(pad)
                return pad
            }
            return C.RESULT_END_OF_INPUT
        }
        owed -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (stream != null) { stream = null; transferEnded() }
        uri = null
    }

    private fun durationOf(songId: String): Long = runBlocking { MusicAssistant.durationMs(songId) }

    private fun wavHeader(dataBytes: Long): ByteArray = wavHeaderFor(dataBytes)

    class Factory : androidx.media3.datasource.DataSource.Factory {
        override fun createDataSource() = MaStreamDataSource()
    }

    private companion object { const val READ_TIMEOUT_MS = 20_000L; const val MAX_PAD_BYTES = 176_400L }
}

/** The 44-byte header of a 44.1 kHz, 16-bit stereo PCM WAV holding [dataBytes] of audio. */
fun wavHeaderFor(dataBytes: Long): ByteArray {
    val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()); b.putInt((36 + dataBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()); b.put("WAVE".toByteArray())
    b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(2); b.putInt(44_100); b.putInt(MaPlayback.BYTES_PER_SECOND); b.putShort(4); b.putShort(16)
    b.put("data".toByteArray()); b.putInt(dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    return b.array()
}
