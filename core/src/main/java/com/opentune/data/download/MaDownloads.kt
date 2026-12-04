package com.opentune.data.download

import com.opentune.data.ma.MaPlayback
import com.opentune.data.ma.MusicAssistant
import com.opentune.playback.wavHeaderFor
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Saves a Music Assistant track on the phone so it plays with no connection.
 * Music Assistant gives out audio only as a stream to a player, so this plays
 * the track on a second player the app registers just for saving (the one you
 * listen on is never interrupted), and writes what arrives as a WAV file.
 * Tracks are saved one at a time, since that player holds one stream.
 */
internal object MaDownloads {
    private val oneAtATime = Mutex()

    /** Writes [songId] to [target]; [onProgress] gets 0..1. Throws on a short or failed stream. */
    suspend fun save(songId: String, target: File, onProgress: (Float) -> Unit): File = oneAtATime.withLock {
        withContext(Dispatchers.IO) {
            val expected = (MusicAssistant.durationMs(songId) * MaPlayback.BYTES_PER_SECOND / 1000) and 3L.inv()
            if (expected <= 0) throw IOException("Music Assistant didn't say how long this track is")
            val stream = MaPlayback.downloads.play(MusicAssistant.uriOf(songId), 0)
            var written = 0L
            try {
                RandomAccessFile(target, "rw").use { out ->
                    out.setLength(0)
                    out.write(wavHeaderFor(expected))
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = stream.read(buf, 0, buf.size, 20_000)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        onProgress((written.toFloat() / expected).coerceIn(0f, 1f))
                    }
                    // A track that ended a little short or long gets a header that tells the truth.
                    if (written < expected / 2) throw IOException("Music Assistant sent only part of the track")
                    out.seek(0)
                    out.write(wavHeaderFor(written and 3L.inv()))
                }
            } finally {
                runCatching { MaPlayback.downloads.stop() }
            }
            target
        }
    }
}
