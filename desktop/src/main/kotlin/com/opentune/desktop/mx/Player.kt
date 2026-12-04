package com.opentune.desktop.mx

import com.opentune.data.ma.MaPlayback
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.Song
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking

/** Where decoded audio goes: the sound card, or a counter in tests. 44.1 kHz, 16-bit, stereo, little-endian. */
interface PcmSink {
    fun write(buffer: ByteArray, length: Int)
    fun pause()
    fun resume()
    fun flush()
    fun close()
    /** Frames played so far by this sink. */
    fun framesPlayed(): Long
}

class SoundCardSink : PcmSink {
    private val line: SourceDataLine = AudioSystem.getSourceDataLine(FORMAT).also { it.open(FORMAT, 44_100 * 4 / 4); it.start() }
    override fun write(buffer: ByteArray, length: Int) { line.write(buffer, 0, length) }
    override fun pause() = line.stop()
    override fun resume() = line.start()
    override fun flush() { line.flush() }
    override fun close() { runCatching { line.stop(); line.flush(); line.close() } }
    override fun framesPlayed(): Long = line.longFramePosition

    companion object { val FORMAT = AudioFormat(44_100f, 16, 2, true, false) }
}

/**
 * Plays a queue of Music Assistant songs on this computer. Each track is a Sendspin stream
 * ([MaPlayback]); its PCM goes to the [PcmSink]. Seeking restarts the stream at a position.
 */
class Player(private val newSink: () -> PcmSink = { SoundCardSink() }) {
    data class State(
        val queue: List<Song> = emptyList(),
        val index: Int = -1,
        val playing: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val loading: Boolean = false,
        val error: String? = null,
        val volume: Float = 1f,
    ) {
        val current: Song? get() = queue.getOrNull(index)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Any()
    @Volatile private var generation = 0
    @Volatile private var paused = false
    @Volatile private var volume = 1f
    @Volatile private var sink: PcmSink? = null
    private var worker: Thread? = null

    fun playQueue(songs: List<Song>, index: Int) {
        if (songs.isEmpty()) return
        _state.value = _state.value.copy(queue = songs, index = index.coerceIn(songs.indices))
        start(0)
    }

    fun toggle() {
        val s = _state.value
        if (s.current == null) return
        paused = !paused
        _state.value = s.copy(playing = !paused)
        if (paused) sink?.pause() else sink?.resume()
    }

    fun next() {
        val s = _state.value
        if (s.index + 1 < s.queue.size) { _state.value = s.copy(index = s.index + 1); start(0) } else stop()
    }

    fun previous() {
        val s = _state.value
        // A few seconds in, previous restarts the song; at the start, it goes back one.
        if (s.positionMs > 3_000 || s.index == 0) start(0)
        else { _state.value = s.copy(index = s.index - 1); start(0) }
    }

    fun seekTo(ms: Long) {
        val s = _state.value
        if (s.current == null) return
        start(ms.coerceIn(0, maxOf(0, s.durationMs - 500)))
    }

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
        _state.value = _state.value.copy(volume = volume)
    }

    fun stop() {
        synchronized(lock) { generation++ }
        paused = false
        sink?.close(); sink = null
        runCatching { MaPlayback.stop() }
        _state.value = _state.value.copy(playing = false, positionMs = 0, loading = false)
    }

    fun skipTo(index: Int) {
        val s = _state.value
        if (index in s.queue.indices) { _state.value = s.copy(index = index); start(0) }
    }

    private fun start(fromMs: Long) {
        val song = _state.value.current ?: return
        val mine = synchronized(lock) { ++generation }
        paused = false
        sink?.close(); sink = null
        _state.value = _state.value.copy(playing = true, loading = true, error = null, positionMs = fromMs, durationMs = _state.value.durationMs)
        worker = Thread({ run(song, fromMs, mine) }, "mixtape-player").apply { isDaemon = true; start() }
    }

    private fun current(gen: Int) = gen == generation

    private fun run(song: Song, fromMs: Long, gen: Int) {
        var out: PcmSink? = null
        try {
            val duration = runBlocking { MusicAssistant.durationMs(song.videoId) }
            if (!current(gen)) return
            _state.value = _state.value.copy(durationMs = duration)
            val stream = MaPlayback.play(MusicAssistant.uriOf(song.videoId), fromMs)
            if (!current(gen)) return
            out = newSink().also { sink = it }
            _state.value = _state.value.copy(loading = false)
            val buffer = ByteArray(16 * 1024)
            var lastReport = 0L
            while (current(gen)) {
                val n = stream.read(buffer, 0, buffer.size, 20_000)
                if (n < 0) break
                val whole = n and 3.inv()
                scale(buffer, whole)
                if (paused) { out.pause(); while (paused && current(gen)) Thread.sleep(40); if (!current(gen)) return; out.resume() }
                out.write(buffer, whole)
                val now = System.currentTimeMillis()
                if (now - lastReport > 200) {
                    lastReport = now
                    _state.value = _state.value.copy(positionMs = fromMs + out.framesPlayed() * 1000 / 44_100)
                }
            }
            if (!current(gen)) return
            // The stream is over: let the sound card play out what it holds, then go on.
            val target = out.framesPlayed()
            Thread.sleep(250)
            finished(song, duration, gen)
        } catch (e: InterruptedException) {
            // replaced by a newer start
        } catch (e: Exception) {
            if (current(gen)) _state.value = _state.value.copy(loading = false, playing = false, error = e.message ?: "Couldn't play this song")
        } finally {
            if (!current(gen)) out?.close()
        }
    }

    private fun finished(song: Song, duration: Long, gen: Int) {
        runCatching { runBlocking { MusicAssistant.markPlayed(song.videoId, (duration / 1000).toInt(), true) } }
        if (!current(gen)) return
        val s = _state.value
        if (s.index + 1 < s.queue.size) { _state.value = s.copy(index = s.index + 1); start(0) }
        else { sink?.close(); sink = null; _state.value = s.copy(playing = false, positionMs = 0) }
    }

    /** Volume as a gain on the 16-bit samples. */
    private fun scale(buffer: ByteArray, length: Int) {
        val v = volume
        if (v >= 0.999f) return
        var i = 0
        while (i + 1 < length) {
            val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort().toInt()
            val scaled = (sample * v).toInt()
            buffer[i] = scaled.toByte()
            buffer[i + 1] = (scaled shr 8).toByte()
            i += 2
        }
    }
}
