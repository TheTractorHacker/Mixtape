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
enum class Repeat { OFF, ALL, ONE }

const val AT_END_OF_SONG = -1L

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
        val shuffle: Boolean = false,
        val repeat: Repeat = Repeat.OFF,
        /** When playback pauses itself: a time in millis, or [AT_END_OF_SONG]. 0 means no timer. */
        val sleepAt: Long = 0,
    ) {
        val current: Song? get() = queue.getOrNull(index)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Any()
    /** The queue as it was before shuffling, so switching shuffle off puts it back. */
    private var baseQueue: List<Song> = emptyList()
    @Volatile private var generation = 0
    @Volatile private var paused = false
    @Volatile private var volume = 1f
    @Volatile private var sink: PcmSink? = null
    private var worker: Thread? = null
    /** A restored queue that hasn't started yet: the first press of play begins it where it was left. */
    @Volatile private var armed = false

    /** When the queue runs out, more of the library follows instead of silence. Off in tests that count songs. */
    @Volatile var keepGoing = true

    /** Puts a queue back as it was (after a restart) without playing it: [toggle] starts it from [positionMs]. */
    fun restore(songs: List<Song>, index: Int, positionMs: Long, durationMs: Long) {
        if (songs.isEmpty() || _state.value.queue.isNotEmpty()) return
        baseQueue = songs
        armed = true; paused = true
        _state.value = _state.value.copy(queue = songs, index = index.coerceIn(songs.indices), positionMs = positionMs, durationMs = durationMs, playing = false)
    }

    fun playQueue(songs: List<Song>, index: Int) {
        if (songs.isEmpty()) return
        val i = index.coerceIn(songs.indices)
        baseQueue = songs
        val s = _state.value
        _state.value = if (s.shuffle) s.copy(queue = listOf(songs[i]) + (songs.filterIndexed { n, _ -> n != i }).shuffled(), index = 0)
        else s.copy(queue = songs, index = i)
        start(0)
    }

    fun toggleShuffle() {
        val s = _state.value
        val now = s.current
        if (!s.shuffle) {
            baseQueue = s.queue
            _state.value = s.copy(shuffle = true, queue = if (now == null) s.queue else listOf(now) + s.queue.filterIndexed { n, _ -> n != s.index }.shuffled(), index = if (now == null) s.index else 0)
        } else {
            val back = baseQueue.ifEmpty { s.queue }
            _state.value = s.copy(shuffle = false, queue = back, index = if (now == null) s.index else back.indexOfFirst { it.videoId == now.videoId }.coerceAtLeast(0))
        }
    }

    fun cycleRepeat() {
        val s = _state.value
        _state.value = s.copy(repeat = when (s.repeat) { Repeat.OFF -> Repeat.ALL; Repeat.ALL -> Repeat.ONE; Repeat.ONE -> Repeat.OFF })
    }

    /** Pauses by itself in [minutes], or at the end of the song when null is passed with [atEndOfSong]. */
    fun setSleep(minutes: Int?, atEndOfSong: Boolean = false) {
        _state.value = _state.value.copy(sleepAt = when { atEndOfSong -> AT_END_OF_SONG; minutes != null -> System.currentTimeMillis() + minutes * 60_000L; else -> 0L })
    }

    fun toggle() {
        val s = _state.value
        if (s.current == null) return
        if (armed) { start(s.positionMs); return }
        paused = !paused
        _state.value = s.copy(playing = !paused)
        if (paused) sink?.pause() else sink?.resume()
    }

    fun next() {
        val s = _state.value
        if (s.index + 1 < s.queue.size) { _state.value = s.copy(index = s.index + 1); start(0) }
        else if (keepGoing && s.current != null) Thread({ if (!more(_state.value)) stop() }, "mixtape-next").apply { isDaemon = true; start() }
        else stop()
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
        paused = false; armed = false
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
            // On the last song of the queue: line up what follows while it plays.
            _state.value.let { st -> if (st.index + 1 >= st.queue.size) prefetchMore(song) }
            val buffer = ByteArray(16 * 1024)
            var lastReport = 0L
            // The server can carry straight on into another track on this same stream (a queue that isn't finished,
            // or "don't stop the music"). Audio past this song's length is that other track: never played as this one.
            val limit = if (duration > 0) maxOf(0L, duration - fromMs) * 176_400L / 1000 + 70_560L else Long.MAX_VALUE
            var got = 0L
            while (current(gen)) {
                val n = stream.read(buffer, 0, buffer.size, 20_000)
                if (n < 0) break
                if (got >= limit) { runCatching { MaPlayback.stop() }; break }
                got += n
                val whole = minOf(n, (limit - (got - n)).coerceAtLeast(0L).toInt()) and 3.inv()
                scale(buffer, whole)
                val sleep = _state.value.sleepAt
                if (sleep > 0 && System.currentTimeMillis() >= sleep) {
                    _state.value = _state.value.copy(sleepAt = 0, playing = false); paused = true
                }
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
        when {
            s.sleepAt == AT_END_OF_SONG -> { sink?.close(); sink = null; _state.value = s.copy(playing = false, positionMs = 0, sleepAt = 0) }
            s.repeat == Repeat.ONE -> start(0)
            s.index + 1 < s.queue.size -> { _state.value = s.copy(index = s.index + 1); start(0) }
            s.repeat == Repeat.ALL -> { _state.value = s.copy(index = 0); start(0) }
            keepGoing && more(s) -> {}
            else -> { sink?.close(); sink = null; _state.value = s.copy(playing = false, positionMs = 0) }
        }
    }

    /** What to play on into, asked for while the last song plays so it's there when that song ends. */
    @Volatile private var ahead: Pair<String, List<Song>>? = null

    private fun prefetchMore(song: Song) {
        if (!keepGoing || ahead?.first == song.videoId) return
        ahead = song.videoId to emptyList()
        Thread({
            val picks = runCatching { runBlocking { com.opentune.data.ma.MaDiscover.radio(song, 30) } }.getOrDefault(emptyList())
            ahead = song.videoId to picks
        }, "mixtape-radio").apply { isDaemon = true; start() }
    }

    /** Appends new music mixed with library songs (as set in Tune your music) that isn't already queued and plays on into it. */
    private fun more(s: State): Boolean {
        val have = s.queue.map { it.videoId }.toSet()
        val seed = s.current
        val ready = ahead?.takeIf { it.first == seed?.videoId }?.second.orEmpty()
        val picks = ready.ifEmpty {
            runCatching { runBlocking { if (seed != null) com.opentune.data.ma.MaDiscover.radio(seed, 30) else MusicAssistant.randomTracks(30) } }.getOrDefault(emptyList())
        }
        val extra = picks.filter { it.videoId !in have }
        if (extra.isEmpty()) return false
        baseQueue = baseQueue + extra
        _state.value = s.copy(queue = s.queue + extra, index = s.queue.size)
        start(0)
        return true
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
