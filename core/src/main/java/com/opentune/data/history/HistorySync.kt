package com.opentune.data.history

import com.opentune.data.DebugLog as Log
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.Song
import com.opentune.data.model.durationMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.coroutineScope

/**
 * Listening history lives on the Music Assistant server, so signing in on a second device brings it along.
 * This device reports what it plays ([reportListen]), reads the server's dated play history back into
 * [History] ([sync]), and sends up what it played while it couldn't reach the server. [History] stays as the
 * offline copy the rest of the app reads.
 */
object HistorySync {
    private const val TAG = "HistorySync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = Mutex()
    private var firstDone = false
    private var lastKey: String? = null

    /** Which server this is, for keeping a play with the server it was made against. */
    fun serverKey(): String? = MusicAssistant.server.value?.let { it.serverId ?: it.url }

    private fun paused() = com.opentune.data.settings.AppSettings.playback.value.pauseListeningHistory
    private const val PAGE = 200
    /** The first read in a run brings in everything the server has, up to what History keeps; later ones just the newest. */
    private const val FIRST_ROWS = 10_000
    private const val LATER_ROWS = 400
    /** Plays made here this long ago and still missing on the server are sent up. */
    private const val RESEND_DAYS = 14L
    private const val SETTLE_MS = 30 * 60_000L

    /**
     * A listen that counted has ended. Music Assistant records plays it streams itself, so the server is asked first
     * and only a play it doesn't have is reported (a downloaded or cached song, or one it didn't see).
     */
    fun reportListen(song: Song, startedAt: Long, heardMs: Long, durationMs: Long?) {
        if (!MusicAssistant.isMa(song.videoId) || MusicAssistant.server.value == null || paused()) return
        val key = serverKey()
        scope.launch {
            delay(2_500)
            // Paused or switched to another server during the wait: nothing is sent.
            if (paused() || serverKey() != key) return@launch
            val recent = MusicAssistant.playHistory(limit = 30, afterMs = startedAt - 60_000)
            if (recent == null) return@launch // no history on this server: nothing to report to
            if (recent.any { it.id == song.videoId && it.playedAt >= startedAt - 60_000 }) return@launch
            val full = durationMs != null && durationMs > 0 && heardMs >= durationMs * 9 / 10
            MusicAssistant.markPlayed(song.videoId, (heardMs / 1000).toInt(), full)
        }
    }

    @Volatile private var lastSyncAt = 0L
    /** Coming back on screen reads the server again at most this often. */
    private const val FOREGROUND_GAP_MS = 10 * 60_000L

    /** [sync], unless one ran in the last few minutes: for the app coming back on screen. */
    fun syncIfStale(now: Long = System.currentTimeMillis()) {
        if (now - lastSyncAt < FOREGROUND_GAP_MS) return
        sync()
    }

    /** Reads the server's play history into [History] and sends up plays made here that the server lacks. */
    fun sync() {
        if (MusicAssistant.server.value == null) return
        lastSyncAt = System.currentTimeMillis()
        scope.launch {
            running.withLock {
                runCatching { run() }.onFailure { Log.w(TAG, "History sync failed", it) }
            }
        }
    }

    private suspend fun run() {
        val key = serverKey() ?: return
        if (key != lastKey) { lastKey = key; firstDone = false }
        val want = if (firstDone) LATER_ROWS else FIRST_ROWS
        val rows = ArrayList<MusicAssistant.ServerPlay>()
        var offset = 0
        while (rows.size < want) {
            val page = MusicAssistant.playHistory(PAGE, offset) ?: return
            rows += page
            if (page.size < PAGE) break
            offset += PAGE
        }
        firstDone = true
        // Cover and length come from the item itself; one lookup per song not already in History.
        val known = History.records.value.associateBy { it.videoId }
        val unknown = rows.map { it.id }.distinct().filter { it !in known }.take(300)
        val looked = HashMap<String, Song?>()
        val gate = Semaphore(4)
        coroutineScope {
            unknown.map { id -> async { gate.withPermit { val s = MusicAssistant.songFor(id); synchronized(looked) { looked[id] = s } } } }.forEach { it.await() }
        }
        val records = rows.mapNotNull { r ->
            val song = looked[r.id]
            val base = known[r.id]
            if (base == null && song == null) return@mapNotNull null // not looked up yet: next time
            val length = (song?.durationText ?: base?.durationText).durationMillis().takeIf { it > 0 }
            PlayRecord(
                r.id, song?.title ?: base!!.title, song?.artist ?: base!!.artist, song?.thumbnailUrl ?: base?.thumbnailUrl,
                song?.durationText ?: base?.durationText, song?.albumName ?: base?.albumName, r.playedAt,
                listenedMs = if (r.seconds > 0) r.seconds * 1000L else length ?: 180_000L,
                explicit = song?.isExplicit ?: base?.explicit, artistId = song?.artistId ?: base?.artistId,
            )
        }
        val added = History.mergeServer(records)
        if (added > 0) Log.d(TAG, "Read $added plays from the server")
        if (!paused() && serverKey() == key) sendMissing(rows, key)
    }

    /** Recent plays made here with no matching play on the server (made offline): sent with the time they happened. */
    private suspend fun sendMissing(rows: List<MusicAssistant.ServerPlay>, key: String) {
        val now = System.currentTimeMillis()
        val byId = rows.groupBy { it.id }
        val oldest = rows.minOfOrNull { it.playedAt } ?: return
        val missing = History.records.value.filter { r ->
            MusicAssistant.isMa(r.videoId) && !r.held && r.server == key && r.playedAt in (maxOf(oldest, now - RESEND_DAYS * 86_400_000L))..(now - SETTLE_MS) &&
                byId[r.videoId]?.any { kotlin.math.abs(it.playedAt - r.playedAt) < History.NEAR_MS } != true
        }
        if (missing.isEmpty()) return
        val result = MusicAssistant.importPlayEvents(missing.map { Triple(it.videoId, it.playedAt, (it.listenedMs / 1000).toInt()) })
        if (result != null) Log.d(TAG, "Sent ${result.first} plays made here to the server")
    }
}
