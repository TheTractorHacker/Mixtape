package com.opentune.data.ma

import com.opentune.data.DebugLog as Log
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Plays Music Assistant tracks on this device: registers the app as a player
 * ([SendspinSession]), asks the server to play a track on it, and hands the
 * audio that arrives to whoever reads the [Stream].
 *
 * One track streams at a time. A new [play] replaces the queue on the server,
 * which ends the previous stream. Seeking asks the server to restart the
 * stream from a position; the old audio is dropped and the new stream replaces it.
 */
/** The two players this app registers with Music Assistant: one for listening, one that only saves tracks for offline use. */
object MaPlayback {
    const val BYTES_PER_SECOND = 44_100 * 2 * 2
    val main = MaPlayer("player", "Mixtape")
    val downloads = MaPlayer("downloads", "Mixtape downloads")
    /** Feeds a cast device: its own player, so casting never cuts off what the phone itself is playing. */
    val cast = MaPlayer("cast", "Mixtape cast")

    /**
     * Extra listening players. The player preloads the next song while this one plays, and a Music Assistant
     * player streams one track at a time: opening the next on the same player cut off the one playing (a skip
     * ahead, a gap, the track restarting). So each open song takes its own player.
     */
    private val spare = listOf(MaPlayer("player2", "Mixtape 2"), MaPlayer("player3", "Mixtape 3"))
    private val busy = HashSet<MaPlayer>()

    /** A player no other song is using; the main one first. If all are busy, the main one is shared. */
    fun acquire(): MaPlayer = synchronized(busy) {
        (listOf(main) + spare).firstOrNull { it !in busy }.also { if (it != null) busy.add(it) } ?: main
    }

    /** Gives [player] back: what it was sending is no longer wanted. */
    fun release(player: MaPlayer) {
        synchronized(busy) { busy.remove(player) }
        player.detach()
    }

    fun play(mediaUri: String, startMs: Long, wanted: () -> Boolean = { true }): MaPlayer.Stream = main.play(mediaUri, startMs, wanted)
    fun stop(wanted: () -> Boolean = { true }) { main.stop(wanted); spare.forEach { it.stop(wanted) } }
    /** Stops what each player is sending, then lets go of their connections: nothing is left streaming on the server. */
    fun release() { (listOf(main) + spare + listOf(downloads, cast)).forEach { it.release() } }
    fun warmUp() { main.warmUp(); spare.first().warmUp() }
}

/**
 * One Sendspin player: its own session and its own entry in Music Assistant's
 * player list, identified by [role] so the listening player and the download
 * player never share a socket (a download must not cut off what is playing).
 */
class MaPlayer(private val role: String, private val label: String) : SendspinSession.Listener {
    private val TAG = "MaPlayer.$role"
    private val BYTES_PER_SECOND = MaPlayback.BYTES_PER_SECOND

    /** Thrown to a reader whose song was replaced by another on the same player. */
    class Superseded : IOException("Another song took over the Music Assistant player")

    /** The server can't play this track here (a format this player can't use, a stream that never started): moving on is right. */
    class TrackProblem(message: String) : IOException(message)

    /** The server can't be reached or stopped sending: the track itself is fine, so playback should wait, not skip. */
    class Unreachable(message: String, cause: Throwable? = null) : IOException(message, cause)

    /** The audio of the track being played, in arrival order. */
    class Stream {
        private val lock = Object()
        private val chunks = ArrayDeque<ByteArray>()
        private var current: ByteArray? = null
        private var at = 0
        @Volatile var started = false
        @Volatile var ended = false
        @Volatile var restarting = false
        @Volatile var failure: String? = null
        /** [failure] is about the track itself, not the connection. */
        @Volatile var trackProblem = false
        /** Another song took this player: the server no longer sends this one, and it must not ask for it back. */
        @Volatile var superseded = false

        /** Bytes of audio taken in since the stream (re)started. */
        @Volatile var received = 0L
            private set

        fun add(pcm: ByteArray) = synchronized(lock) { chunks.addLast(pcm); received += pcm.size; lock.notifyAll() }

        fun reset() = synchronized(lock) { chunks.clear(); current = null; at = 0; ended = false; received = 0; lock.notifyAll() }

        /** Drops the audio waiting to be read, leaving the stream open: more follows. */
        fun clear() = synchronized(lock) { chunks.clear(); current = null; at = 0; lock.notifyAll() }

        fun signal() = synchronized(lock) { lock.notifyAll() }

        /** Copies up to [length] bytes, waiting for audio. Returns -1 at the end of the track. */
        fun read(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Long): Int = synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                if (superseded) throw Superseded()
                failure?.let { throw if (trackProblem) TrackProblem(it) else Unreachable(it) }
                val cur = current
                if (cur != null && at < cur.size) {
                    val n = minOf(length, cur.size - at)
                    System.arraycopy(cur, at, buffer, offset, n)
                    at += n
                    return n
                }
                if (chunks.isNotEmpty()) { current = chunks.removeFirst(); at = 0; continue }
                if (ended && !restarting) return -1
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) throw Unreachable("Music Assistant stopped sending audio")
                lock.wait(left)
            }
            @Suppress("UNREACHABLE_CODE") -1
        }

        /** Waits until the server says the stream has started. */
        fun awaitStart(timeoutMs: Long) = synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!started) {
                if (superseded) throw Superseded()
                failure?.let { throw if (trackProblem) TrackProblem(it) else Unreachable(it) }
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) throw TrackProblem("Music Assistant didn't start the stream")
                lock.wait(left)
            }
        }
    }

    private var session: SendspinSession? = null
    private var playerId: String? = null
    private var playerName: String = ""
    @Volatile private var stream = Stream()

    private val lock = Any()
    /**
     * One start (or seek, or stop) at a time on this player. Two starts racing on the one server player could each
     * send their track and then read the other's audio: the right title over the wrong song.
     */
    private val playLock = Any()

    /** Connects, registers, and finds the player entry Music Assistant made for this device. */
    private fun ensureReady(): String = synchronized(lock) {
        val s = session
        val id = playerId
        if (s != null && !s.closed && id != null) return id
        session?.close(); session = null; playerId = null
        val server = MusicAssistant.server.value ?: throw IOException("No Music Assistant server connected")
        val clientId = MusicAssistant.clientId(role)
        val name = "$label (${android.os.Build.MODEL ?: "phone"} ${clientId.take(4)})"
        playerName = name
        val fresh = SendspinSession(server.url, server.token, clientId, name, this)
        fresh.connect()
        session = fresh
        // Music Assistant adds the player to its list a moment after the hello; its id is not the client id.
        val found = runBlocking {
            var result: String? = null
            for (i in 0 until 90) {
                val list = MusicAssistant.command("players/all") as? JsonArray ?: JsonArray(emptyList())
                result = list.map { it.jsonObject }.lastOrNull { it["name"].str() == name && it["available"].bool() != false }?.get("player_id").str()
                if (result != null) break
                kotlinx.coroutines.delay(500)
            }
            result
        } ?: run { fresh.close(); session = null; throw IOException("Music Assistant didn't list this device as a player") }
        keepToItsSong(found)
        playerId = found
        return found
    }

    /**
     * Turns off the server's Autoplay ("don't stop the music") for this player's queue. It is on by default, and then
     * the server runs on from the song asked for into one it picked itself: that is heard before the app moves to its
     * own next song. The app chooses what follows. Speakers keep their setting.
     */
    private fun keepToItsSong(id: String) {
        // The older name of the command: servers before 2.11 know no other, and 2.11 still takes it.
        runCatching {
            runBlocking {
                MusicAssistant.command("player_queues/dont_stop_the_music", buildJsonObject {
                    put("queue_id", id); put("dont_stop_the_music_enabled", false)
                })
            }
        }.onFailure { Log.w(TAG, "couldn't turn Autoplay off: ${it.message}") }
    }

    /** Registers this device in the background, so the first tap on a track doesn't wait for the server to list it. */
    fun warmUp() {
        if (MusicAssistant.server.value == null) return
        Thread({ runCatching { ensureReady() }.onFailure { Log.w(TAG, "warm-up failed: ${it.message}") } }, "ma-warmup").apply { isDaemon = true }.start()
    }

    /**
     * Starts [mediaUri] on this device. Returns once the server has begun streaming it, from [startMs] (the server
     * starts on a whole second: [startMs] is rounded down to one). [wanted] is asked before anything is sent: a start
     * that is no longer wanted by the time it gets its turn throws [Superseded] instead of taking the player.
     */
    fun play(mediaUri: String, startMs: Long, wanted: () -> Boolean = { true }): Stream {
        val next = Stream()
        val id: String
        synchronized(playLock) {
            if (!wanted()) throw Superseded()
            id = ensureReady()
            if (!wanted()) throw Superseded()
            val previous = stream
            // Whoever was reading the song this replaces finds out, instead of asking for it straight back.
            if (previous.started && !previous.ended) { previous.superseded = true; previous.signal(); Log.d(TAG, "song replaced while still playing") }
            stream = next
            runBlocking {
                MusicAssistant.command("player_queues/play_media", buildJsonObject {
                    put("queue_id", id); put("media", mediaUri); put("option", "replace")
                })
            }
            next.awaitStart(START_TIMEOUT_MS)
            if (startMs > 500) seek(next, startMs)
        }
        if (startMs > 10_000) verifySeek(id, next, startMs, wanted)
        return next
    }

    /**
     * Reopening a song partway in must continue from there. If the server took the seek but is really back near
     * the start (a seek it ignored, or applied before the song had started), the audio would restart from the
     * beginning while the timer reads on: so it asks where the server is, and seeks again if it isn't there.
     * It stops checking as soon as the song is no longer the one wanted here.
     */
    private fun verifySeek(id: String, target: Stream, startMs: Long, wanted: () -> Boolean) {
        fun mine() = stream === target && !target.superseded && wanted()
        repeat(3) { attempt ->
            Thread.sleep(900)
            if (!mine()) return
            val at = runCatching {
                val q = runBlocking { MusicAssistant.command("player_queues/get", buildJsonObject { put("queue_id", id) }) } as? kotlinx.serialization.json.JsonObject
                ((q?.get("elapsed_time") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.times(1000))?.toLong()
            }.getOrNull() ?: return
            Log.d(TAG, "seek check ${attempt + 1}: wanted ${startMs}ms, the server is at ${at}ms")
            if (at >= startMs / 2) return
            synchronized(playLock) {
                if (!mine()) return
                Log.w(TAG, "the server restarted the song near its start, not at ${startMs}ms: seeking again")
                seek(target, startMs)
            }
        }
    }

    /** Restarts the stream at [positionMs]: the audio so far is dropped, the stream the server sends next replaces it. */
    private fun seek(target: Stream, positionMs: Long) {
        val id = playerId ?: return
        target.restarting = true
        target.reset()
        target.started = false
        runBlocking {
            MusicAssistant.command("player_queues/seek", buildJsonObject { put("queue_id", id); put("position", positionMs / 1000) })
        }
        target.awaitStart(START_TIMEOUT_MS)
    }

    /** The stream the server's messages go to now. */
    internal fun streamNow(): Stream = stream

    /** Lets go of the current stream: audio still arriving for it is dropped. */
    fun detach() { stream = Stream() }

    /**
     * Stops what's playing on the server, e.g. when the app's player is released. [wanted] is asked once it is this
     * stop's turn: a stop overtaken by a newer start must not cut that start off.
     */
    fun stop(wanted: () -> Boolean = { true }) {
        synchronized(playLock) {
            val id = playerId ?: return
            if (!wanted()) return
            runCatching { runBlocking { MusicAssistant.command("player_queues/stop", buildJsonObject { put("queue_id", id) }) } }
                .onFailure { Log.w(TAG, "stop failed", it) }
        }
    }

    /** Stops the server sending (a closed socket alone can leave it streaming to the player) and lets go of the connection. */
    fun release() {
        if (playerId != null && session?.closed == false) stop()
        synchronized(lock) { session?.close(); session = null; playerId = null }
    }

    override fun onStreamStart(codec: String, sampleRate: Int, channels: Int, bitDepth: Int) {
        val s = stream
        if (codec != "pcm" || sampleRate != 44_100 || channels != 2 || bitDepth != 16) {
            s.trackProblem = true
            s.failure = "Music Assistant sent $codec $sampleRate/$channels/$bitDepth, which this player can't use"
            s.signal(); return
        }
        if (s.started && !s.restarting && s.received >= BYTES_PER_SECOND) {
            // Nobody asked for this start: the server went on by itself to another track (the rest of its queue,
            // or "don't stop the music"). That's the end of the song this stream was for; what follows isn't it.
            Log.d(TAG, "the server started another track by itself; ending this stream")
            s.ended = true
            s.signal(); return
        }
        // A new stream replaces whatever was buffered (a seek restarts the stream, or the server began again at once).
        if (s.restarting || s.started) s.reset()
        s.ended = false
        s.restarting = false
        s.started = true
        s.signal()
    }

    override fun onStreamEnd() {
        val s = stream
        Log.d(TAG, "stream ended (started=${s.started}, restarting=${s.restarting})")
        // The end of a stream this one hasn't started yet is the end of the song it replaced.
        if (s.started && !s.restarting) { s.ended = true }
        s.signal()
    }

    override fun onStreamClear() {
        val s = stream
        Log.d(TAG, "stream cleared (restarting=${s.restarting})")
        s.clear()
    }

    override fun onAudio(pcm: ByteArray) {
        val s = stream
        if (s.started && !s.restarting && !s.ended) s.add(pcm)
    }

    override fun onClosed(reason: String) {
        val s = stream
        if (!s.ended) { s.failure = "Lost the connection to Music Assistant"; s.signal() }
        synchronized(lock) { session = null; playerId = null }
    }

    private fun kotlinx.serialization.json.JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun kotlinx.serialization.json.JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private companion object { const val START_TIMEOUT_MS = 20_000L }
}
