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

/** A song's audio as it arrives: [read] returns -1 at its end. */
fun interface SongAudio {
    fun read(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Long): Int
}

/** Where songs come from and where plays go: the Music Assistant server, or a stand-in in tests. */
interface SongSource {
    fun durationMs(song: Song): Long
    /**
     * Starts [song] on the server from [startMs], a whole second. [wanted] is asked once it is this start's turn on the
     * server player: a start no longer wanted throws instead of taking the player from a newer one.
     */
    fun open(song: Song, startMs: Long, wanted: () -> Boolean): SongAudio
    /** Stops the server sending, unless [wanted] says a newer start has come since. */
    fun stop(wanted: () -> Boolean)
    /** What to play on into after [seed] (new music mixed with the library), or random library songs without one. */
    fun radio(seed: Song?): List<Song>
    /** [song], started at [startedAt], played to its end. */
    fun played(song: Song, startedAt: Long, durationMs: Long)
}

/** The Music Assistant server, through this computer's Sendspin player. */
object MaSongSource : SongSource {
    override fun durationMs(song: Song) = runBlocking { MusicAssistant.durationMs(song.videoId) }
    override fun open(song: Song, startMs: Long, wanted: () -> Boolean): SongAudio {
        val stream = MaPlayback.play(MusicAssistant.uriOf(song.videoId), startMs, wanted)
        return SongAudio(stream::read)
    }
    override fun stop(wanted: () -> Boolean) { runCatching { MaPlayback.stop(wanted) } }
    override fun radio(seed: Song?): List<Song> = runCatching {
        runBlocking { if (seed != null) com.opentune.data.ma.MaDiscover.radio(seed, 30) else MusicAssistant.randomTracks(30) }
    }.getOrDefault(emptyList())

    /**
     * Music Assistant records the plays it streams itself, so the server is asked first and only a play it doesn't
     * have is reported, as the phone does (HistorySync.reportListen): reporting every one counted each play twice.
     */
    override fun played(song: Song, startedAt: Long, durationMs: Long) {
        val server = MusicAssistant.server.value ?: return
        Thread({
            runCatching {
                Thread.sleep(2_500)
                if (MusicAssistant.server.value?.url != server.url) return@runCatching
                val recent = runBlocking { MusicAssistant.playHistory(limit = 30, afterMs = startedAt - 60_000) } ?: return@runCatching
                if (recent.any { it.id == song.videoId && it.playedAt >= startedAt - 60_000 }) return@runCatching
                runBlocking { MusicAssistant.markPlayed(song.videoId, (durationMs / 1000).toInt(), true) }
            }
        }, "mixtape-played").apply { isDaemon = true; start() }
    }
}

/**
 * Plays a queue of Music Assistant songs on this computer. Each track is a Sendspin stream
 * ([MaPlayback]); its PCM goes to the [PcmSink]. Seeking restarts the stream at a position.
 *
 * Every change to what plays (a tap, a media key, the end of a song, more music arriving) happens under one lock and
 * starts a new generation; work from an older generation (a start still waiting on the server, a radio fetch, a song
 * that just ended) finds itself out of date and changes nothing.
 */
enum class Repeat { OFF, ALL, ONE }

const val AT_END_OF_SONG = -1L

class Player(
    private val source: SongSource = MaSongSource,
    private val newSink: () -> PcmSink = { SoundCardSink() },
) {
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
    /** A queue that isn't playing (restored after a restart, or run to its end): play begins it where it is. */
    @Volatile private var armed = false
    /** The generation whose server stream was stopped during a long pause: resuming it starts the stream again. */
    @Volatile private var releasedGen = -1

    /** When the queue runs out, more of the library follows instead of silence. Off in tests that count songs. */
    @Volatile var keepGoing = true

    private fun current(gen: Int) = gen == generation

    /** Kept for "Copy log" in Settings, so a skip can be explained afterwards. */
    private fun log(message: String) = com.opentune.data.AppLog.add('I', "Player", message)

    /** Changes the state if [gen] is still the one playing. */
    private inline fun setIf(gen: Int, change: (State) -> State) = synchronized(lock) {
        if (current(gen)) _state.value = change(_state.value)
    }

    /** Puts a queue back as it was (after a restart) without playing it: [toggle] starts it from [positionMs]. */
    fun restore(songs: List<Song>, index: Int, positionMs: Long, durationMs: Long) { synchronized(lock) {
        if (songs.isEmpty() || _state.value.queue.isNotEmpty()) return
        baseQueue = songs
        armed = true; paused = true
        _state.value = _state.value.copy(queue = songs, index = index.coerceIn(songs.indices), positionMs = positionMs, durationMs = durationMs, playing = false)
    } }

    fun playQueue(songs: List<Song>, index: Int) { synchronized(lock) {
        if (songs.isEmpty()) return
        val i = index.coerceIn(songs.indices)
        baseQueue = songs
        val s = _state.value
        _state.value = if (s.shuffle) s.copy(queue = listOf(songs[i]) + (songs.filterIndexed { n, _ -> n != i }).shuffled(), index = 0)
        else s.copy(queue = songs, index = i)
        start(0)
    } }

    fun toggleShuffle() { synchronized(lock) {
        val s = _state.value
        val now = s.current
        if (!s.shuffle) {
            baseQueue = s.queue
            _state.value = s.copy(shuffle = true, queue = if (now == null) s.queue else listOf(now) + s.queue.filterIndexed { n, _ -> n != s.index }.shuffled(), index = if (now == null) s.index else 0)
        } else {
            val back = baseQueue.ifEmpty { s.queue }
            _state.value = s.copy(shuffle = false, queue = back, index = if (now == null) s.index else back.indexOfFirst { it.videoId == now.videoId }.coerceAtLeast(0))
        }
    } }

    fun cycleRepeat() { synchronized(lock) {
        val s = _state.value
        _state.value = s.copy(repeat = when (s.repeat) { Repeat.OFF -> Repeat.ALL; Repeat.ALL -> Repeat.ONE; Repeat.ONE -> Repeat.OFF })
    } }

    /** Pauses by itself in [minutes], or at the end of the song when null is passed with [atEndOfSong]. */
    fun setSleep(minutes: Int?, atEndOfSong: Boolean = false) { synchronized(lock) {
        _state.value = _state.value.copy(sleepAt = when { atEndOfSong -> AT_END_OF_SONG; minutes != null -> System.currentTimeMillis() + minutes * 60_000L; else -> 0L })
    } }

    fun toggle() { synchronized(lock) {
        val s = _state.value
        if (s.current == null) return
        // Not started yet, or paused so long that the server was told to stop: start the stream again from here.
        if (armed || (paused && releasedGen == generation)) { start(s.positionMs); return }
        if (paused) { paused = false; _state.value = s.copy(playing = true); sink?.resume() }
        else pauseNow()
    } }

    fun next() { synchronized(lock) {
        val s = _state.value
        log("next asked at ${s.positionMs / 1000}s")
        when {
            s.index + 1 < s.queue.size -> { _state.value = s.copy(index = s.index + 1); start(0) }
            s.repeat == Repeat.ALL && s.queue.isNotEmpty() -> { _state.value = s.copy(index = 0); start(0) }
            // The last song: radio follows, as it would at the song's end. This song plays on until it's there.
            keepGoing && s.current != null -> {
                val gen = generation
                _state.value = s.copy(loading = true)
                Thread({ more(gen, ended = false) }, "mixtape-next").apply { isDaemon = true; start() }
            }
            else -> stop()
        }
    } }

    fun previous() { synchronized(lock) {
        val s = _state.value
        if (s.current == null) return
        // A few seconds in, previous restarts the song; at the start, it goes back one.
        if (s.positionMs > 3_000 || s.index == 0) start(0)
        else { _state.value = s.copy(index = s.index - 1); start(0) }
    } }

    fun seekTo(ms: Long) { synchronized(lock) {
        val s = _state.value
        if (s.current == null) return
        start(ms.coerceIn(0, maxOf(0, s.durationMs - 500)))
    } }

    fun setVolume(v: Float) { synchronized(lock) {
        volume = v.coerceIn(0f, 1f)
        _state.value = _state.value.copy(volume = volume)
    } }

    fun stop() {
        val gen = synchronized(lock) {
            val gen = ++generation
            paused = true; armed = true
            sink?.close(); sink = null
            _state.value = _state.value.copy(playing = false, positionMs = 0, loading = false)
            gen
        }
        // Off the caller's thread (the window, a button); skipped if something new starts first.
        Thread({ source.stop { current(gen) } }, "mixtape-stop").apply { isDaemon = true; start() }
    }

    fun skipTo(index: Int) { synchronized(lock) {
        val s = _state.value
        if (index in s.queue.indices) { _state.value = s.copy(index = index); start(0) }
    } }

    /**
     * Pauses (called holding [lock]). The server goes on sending while paused and that audio piles up here, so after a
     * while it is told to stop; play then starts the stream again from where it was ([toggle]).
     */
    private fun pauseNow() {
        paused = true
        sink?.pause()
        _state.value = _state.value.copy(playing = false)
        val gen = generation
        val pause = ++pauses
        Thread({
            Thread.sleep(PAUSE_HOLD_MS)
            val stopIt = synchronized(lock) {
                if (!paused || pause != pauses || !current(gen) || releasedGen == gen || armed) return@synchronized false
                releasedGen = gen
                sink?.let { out -> _state.value = _state.value.copy(positionMs = playedFrom + out.framesPlayed() * 1000 / 44_100) }
                true
            }
            if (stopIt) source.stop { current(gen) && paused }
        }, "mixtape-pause").apply { isDaemon = true; start() }
    }

    /** Counts pauses, so a pause's timer knows whether play was pressed and it was paused again since. */
    @Volatile private var pauses = 0

    /** Where the stream now playing began, in the song, for working out the position from the sink. */
    @Volatile private var playedFrom = 0L

    /** Plays the current song from [fromMs]. Called holding [lock]. [resumes] counts restarts after the stream ended early. */
    private fun start(fromMs: Long, resumes: Int = 0) {
        val song = _state.value.current ?: return
        val mine = ++generation
        log("start \"${song.title}\" from ${fromMs / 1000}s" + if (resumes > 0) " (again, $resumes)" else "")
        paused = false; armed = false
        sink?.close(); sink = null
        _state.value = _state.value.copy(playing = true, loading = true, error = null, positionMs = fromMs)
        Thread({ run(song, fromMs, mine, resumes) }, "mixtape-player").apply { isDaemon = true; start() }
    }

    private fun run(song: Song, fromMs: Long, gen: Int, resumes: Int) {
        var out: PcmSink? = null
        var duration = 0L
        try {
            duration = source.durationMs(song)
            if (!current(gen)) return
            setIf(gen) { it.copy(durationMs = duration) }
            // The server starts on a whole second: start at the second the position is in and drop the part of it before.
            val second = fromMs / 1000 * 1000
            var skip = ((fromMs - second) * BYTES_PER_SECOND / 1000).toInt() and 3.inv()
            val stream = source.open(song, second) { current(gen) }
            val sinkNow = newSink()
            synchronized(lock) {
                if (!current(gen)) { sinkNow.close(); return }
                out = sinkNow; sink = sinkNow; playedFrom = fromMs
                _state.value = _state.value.copy(loading = false)
                // On the last song of the queue: line up what follows while it plays.
                _state.value.let { st -> if (st.index + 1 >= st.queue.size) prefetchMore(song) }
            }
            val sound = out!!
            val startedAt = System.currentTimeMillis() - fromMs
            val buffer = ByteArray(16 * 1024)
            var lastReport = 0L
            // The server can carry straight on into another track on this same stream (a queue that isn't finished,
            // or "don't stop the music"). Audio past this song's length is that other track: never played as this one.
            val limit = songBytesLimit(duration, fromMs)
            var got = 0L
            var endedEarly = false
            while (current(gen)) {
                val n = stream.read(buffer, 0, buffer.size, 20_000)
                if (n < 0) { endedEarly = duration > 0 && got < limit - RESUME_IF_SHORT_BY_BYTES; break }
                var from = 0
                if (skip > 0) { val d = minOf(skip, n); skip -= d; from = d; if (from == n) continue }
                if (got >= limit) { log("\"${song.title}\": the server sent past its ${duration / 1000}s, stopping it there"); source.stop { current(gen) }; break }
                val usable = n - from
                val whole = minOf(usable.toLong(), limit - got).toInt() and 3.inv()
                got += usable
                if (from > 0) System.arraycopy(buffer, from, buffer, 0, usable)
                scale(buffer, whole)
                val sleep = _state.value.sleepAt
                if (sleep > 0 && System.currentTimeMillis() >= sleep) {
                    synchronized(lock) {
                        if (current(gen) && !paused) { _state.value = _state.value.copy(sleepAt = 0); pauseNow() }
                    }
                }
                if (paused) {
                    setIf(gen) { it.copy(positionMs = fromMs + sound.framesPlayed() * 1000 / 44_100) }
                    while (paused && current(gen)) Thread.sleep(40)
                    if (!current(gen)) return
                }
                sound.write(buffer, whole)
                val now = System.currentTimeMillis()
                if (now - lastReport > 200) {
                    lastReport = now
                    setIf(gen) { it.copy(positionMs = fromMs + sound.framesPlayed() * 1000 / 44_100) }
                }
            }
            if (!current(gen)) return
            log("\"${song.title}\": the stream ended at ${(fromMs + got * 1000 / BYTES_PER_SECOND) / 1000}s of ${duration / 1000}s")
            if (endedEarly && resumes < MAX_RESUMES) {
                // The stream stopped well short of the song's end (a drop, or the server went on to another track):
                // the song carries on from where it got to rather than ending there.
                synchronized(lock) { if (current(gen)) start(fromMs + got * 1000 / BYTES_PER_SECOND, resumes + 1) }
                return
            }
            // The stream is over: let the sound card play out what it holds, then go on.
            Thread.sleep(250)
            finished(song, startedAt, duration, gen)
        } catch (e: InterruptedException) {
            // replaced by a newer start
        } catch (e: Exception) {
            if (!current(gen) || e is com.opentune.data.ma.MaPlayer.Superseded) return
            // Starting again near the end of a song whose stated length runs past its audio: it's over, go on.
            if (resumes > 0 && e is com.opentune.data.ma.MaPlayer.TrackProblem) { finished(song, System.currentTimeMillis(), duration, gen); return }
            log("\"${song.title}\" failed: ${e.javaClass.simpleName}: ${e.message}")
            synchronized(lock) {
                if (current(gen)) {
                    // Play tries the song again from where it stopped.
                    armed = true; paused = true
                    _state.value = _state.value.copy(loading = false, playing = false, error = e.message ?: "Couldn't play this song")
                }
            }
        } finally {
            if (!current(gen)) out?.close()
        }
    }

    private fun finished(song: Song, startedAt: Long, duration: Long, gen: Int) {
        var needMore = false
        synchronized(lock) {
            if (!current(gen)) return
            source.played(song, startedAt, duration)
            val s = _state.value
            when {
                s.sleepAt == AT_END_OF_SONG -> endPlayback(sleepOff = true)
                s.repeat == Repeat.ONE -> start(0)
                s.index + 1 < s.queue.size -> { _state.value = s.copy(index = s.index + 1); start(0) }
                s.repeat == Repeat.ALL -> { _state.value = s.copy(index = 0); start(0) }
                keepGoing -> needMore = true
                else -> endPlayback()
            }
        }
        if (needMore) more(gen, ended = true)
    }

    /**
     * Nothing more to play (or the sleep timer at a song's end): silence, with the server told to stop too (it may
     * have gone on into its own radio). Play starts the current song again. Called holding [lock].
     */
    private fun endPlayback(sleepOff: Boolean = false) {
        val gen = ++generation
        paused = true; armed = true
        sink?.close(); sink = null
        _state.value = _state.value.copy(playing = false, loading = false, positionMs = 0, sleepAt = if (sleepOff) 0 else _state.value.sleepAt)
        Thread({ source.stop { current(gen) } }, "mixtape-stop").apply { isDaemon = true; start() }
    }

    /** What to play on into, asked for while the last song plays so it's there when that song ends. */
    @Volatile private var ahead: Pair<String, List<Song>>? = null

    private fun prefetchMore(song: Song) {
        if (!keepGoing || ahead?.first == song.videoId) return
        ahead = song.videoId to emptyList()
        Thread({ ahead = song.videoId to source.radio(song) }, "mixtape-radio").apply { isDaemon = true; start() }
    }

    /**
     * Appends new music mixed with library songs (as set in Tune your music) that isn't already queued and plays on
     * into it, if [gen] is still what's playing once the music has been fetched: a song picked meanwhile stays.
     * [ended]: the last song has finished (rather than Next pressed while it plays).
     */
    private fun more(gen: Int, ended: Boolean) {
        val seed = _state.value.current
        val ready = ahead?.takeIf { it.first == seed?.videoId }?.second.orEmpty()
        val picks = ready.ifEmpty { source.radio(seed) }
        synchronized(lock) {
            if (!current(gen)) return
            val s = _state.value
            val have = s.queue.map { it.videoId }.toSet()
            val extra = picks.filter { it.videoId !in have }
            if (extra.isEmpty()) {
                // Nothing to add: a song that ended is the end; one still playing (Next on the last song) plays on.
                if (ended) endPlayback() else _state.value = s.copy(loading = false)
                return
            }
            baseQueue = baseQueue + extra
            _state.value = s.copy(queue = s.queue + extra, index = s.queue.size)
            start(0)
        }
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

    internal companion object {
        const val BYTES_PER_SECOND = 176_400L
        /** How far past a song's stated length its audio may run (a length rounded down, a slow last chunk). */
        const val SLACK_BYTES = BYTES_PER_SECOND * 3 / 2
        /** An end this far short of the song's length is a drop, not the real end: the song is started again there. */
        const val RESUME_IF_SHORT_BY_BYTES = BYTES_PER_SECOND * 3
        const val MAX_RESUMES = 2
        /** Paused this long, the server is told to stop sending. */
        const val PAUSE_HOLD_MS = 15_000L

        /** The most audio a song of [durationMs], started at [fromMs], may give before what follows is another track. */
        fun songBytesLimit(durationMs: Long, fromMs: Long): Long =
            if (durationMs > 0) maxOf(0L, durationMs - fromMs) * BYTES_PER_SECOND / 1000 + SLACK_BYTES else Long.MAX_VALUE
    }
}
