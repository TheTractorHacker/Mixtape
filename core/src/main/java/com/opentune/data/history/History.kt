package com.opentune.data.history

import android.content.Context
import com.opentune.data.DebugLog as Log
import com.opentune.data.model.Song
import com.opentune.data.model.durationMillis
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** One listen: a track that played long enough to count. */
@Serializable
data class PlayRecord(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val albumName: String? = null,
    val playedAt: Long,
    val listenedMs: Long = 0,
    val explicit: Boolean? = null,
    val artistId: String? = null,
    /** A listen made elsewhere on the account (YouTube Music, another app), brought in from its history. */
    val fromAccount: Boolean = false,
    /** Made while listening history was paused: never sent to the server. */
    val held: Boolean = false,
    /** The Music Assistant server this play was made against, so it is only ever sent to that one. */
    val server: String? = null,
) {
    fun toSong() = Song(videoId, title, artist, thumbnailUrl, durationText, albumName = albumName, isExplicit = explicit, artistId = artistId)
}

data class TopEntry(val key: String, val title: String, val subtitle: String, val thumbnailUrl: String?, val plays: Int, val listenedMs: Long, val song: Song?)

data class ReplaySummary(
    val totalPlays: Int,
    val listenedMs: Long,
    /** How many different songs and artists were played; the top lists stop at 25. */
    val songCount: Int,
    val artistCount: Int,
    /** How many different albums, among the listens that name one. */
    val albumCount: Int = 0,
    val topSongs: List<TopEntry>,
    val topArtists: List<TopEntry>,
    val topAlbums: List<TopEntry>,
    /** Time listened in each hour of the day, midnight first, in the phone's time zone. */
    val byHour: List<Long> = List(24) { 0L },
    /** Time listened on each day of the week, Monday first. */
    val byWeekday: List<Long> = List(7) { 0L },
    /** Days with any listening. */
    val activeDays: Int = 0,
    /** The day with the most listening (its start, in ms) and how long it was. */
    val biggestDay: Pair<Long, Long>? = null,
    /**
     * How much of each song was heard, 0..1, over listens made here whose length is known; null when there are
     * too few to say. Low means a lot of skipping.
     */
    val completion: Float? = null,
)

/**
 * Listening history, kept on this device only, in one JSON file. Written by
 * the playback service, read by Home's Recents, the Library and Replay.
 */
object History {
    private const val MAX_RECORDS = 10_000
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(PlayRecord.serializer())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var file: File? = null

    private val _records = MutableStateFlow<List<PlayRecord>>(emptyList())
    /** Newest first. */
    val records: StateFlow<List<PlayRecord>> = _records.asStateFlow()

    private var saved: com.opentune.data.SavedFile? = null

    @OptIn(FlowPreview::class)
    fun init(context: Context) {
        val f = File(context.filesDir, "history.json")
        file = f
        val store = com.opentune.data.SavedFile(f, "History").also { saved = it }
        // History that won't read is kept aside, never saved over with an empty list.
        _records.value = store.read(emptyList()) { json.decodeFromString(serializer, it) }
        scope.launch {
            _records.drop(1).onEach { store.dirty = true }.debounce(1_500).collect { list ->
                runCatching { store.write(json.encodeToString(serializer, list)) }
                    .onFailure { Log.w("History", "Couldn't save history", it) }
            }
        }
    }

    /** Saves at once a change still waiting for its save: the app is leaving the screen or closing. */
    fun flush() { saved?.flushIfDirty { json.encodeToString(serializer, _records.value) } }

    /** Records a listen and returns its key for [updateListened]. */
    fun record(song: Song, listenedMs: Long, held: Boolean = false, server: String? = null): Long {
        val now = System.currentTimeMillis()
        val r = PlayRecord(song.videoId, song.title, song.artist, song.thumbnailUrl, song.durationText, song.albumName, now, listenedMs, song.isExplicit, song.artistId, held = held, server = server)
        _records.value = (listOf(r) + _records.value).take(MAX_RECORDS)
        return now
    }

    /**
     * Brings in listens from the account's own history: [sections] as YouTube
     * Music groups it ("Today", "Yesterday", "This week"), newest first. A song
     * already in this history on that day (played here, and so reported there,
     * or brought in before) isn't added again. YouTube Music doesn't say when in
     * the day, so each is placed in order through its day.
     */
    fun mergeAccount(sections: List<Pair<String, List<Song>>>, now: Long = System.currentTimeMillis()) {
        val added = accountListens(_records.value, sections, now)
        if (added.isEmpty()) return
        _records.value = (_records.value + added).sortedByDescending { it.playedAt }.take(MAX_RECORDS)
    }

    internal fun accountListens(existing: List<PlayRecord>, sections: List<Pair<String, List<Song>>>, now: Long): List<PlayRecord> {
        val day = 24 * 3_600_000L
        val clock = java.util.Calendar.getInstance().apply { timeInMillis = now }
        clock.set(java.util.Calendar.HOUR_OF_DAY, 0); clock.set(java.util.Calendar.MINUTE, 0)
        clock.set(java.util.Calendar.SECOND, 0); clock.set(java.util.Calendar.MILLISECOND, 0)
        val today = clock.timeInMillis
        val out = mutableListOf<PlayRecord>()
        for ((title, songs) in sections) {
            // The window the section covers, and where in it to place its songs.
            val (from, to) = when (title.trim().lowercase()) {
                "today" -> today to now
                "yesterday" -> today - day to today
                "this week" -> today - 6 * day to today - day
                else -> continue
            }
            val step = ((to - from) / (songs.size + 1)).coerceIn(1_000L, 10 * 60_000L)
            songs.forEachIndexed { i, song ->
                val known = (existing + out).any { it.videoId == song.videoId && it.playedAt in from - day..now }
                if (known) return@forEachIndexed
                val length = song.durationText.durationMillis() ?: 180_000L
                out += PlayRecord(
                    song.videoId, song.title, song.artist, song.thumbnailUrl, song.durationText, song.albumName,
                    playedAt = (to - (i + 1) * step).coerceAtLeast(from), listenedMs = length,
                    explicit = song.isExplicit, artistId = song.artistId, fromAccount = true,
                )
            }
        }
        return out
    }

    /**
     * Adds listens brought in from elsewhere (a YouTube Music export), each with its own time. One already here
     * (same song, within a minute) isn't added twice, so importing the same file again changes nothing.
     */
    fun addImported(listens: List<PlayRecord>): Int {
        if (listens.isEmpty()) return 0
        val seen = HashSet<String>()
        _records.value.forEach { seen += "${it.videoId}|${it.playedAt / 60_000}" }
        val fresh = listens.filter { seen.add("${it.videoId}|${it.playedAt / 60_000}") }
        if (fresh.isEmpty()) return 0
        _records.value = (_records.value + fresh).sortedByDescending { it.playedAt }.take(MAX_RECORDS)
        return fresh.size
    }

    /**
     * Adds plays read from the server's history. A play already here (same song, within a quarter of an hour of
     * a local one: this device reported it, so the two clocks differ a little) isn't added twice. Returns how many were added.
     */
    fun mergeServer(plays: List<PlayRecord>): Int {
        if (plays.isEmpty()) return 0
        val byId = _records.value.groupBy { it.videoId }
        val taken = HashMap<String, MutableList<Long>>()
        val fresh = plays.filter { p ->
            val near = { at: Long -> kotlin.math.abs(at - p.playedAt) < NEAR_MS }
            val dup = byId[p.videoId]?.any { near(it.playedAt) } == true || taken[p.videoId]?.any(near) == true
            if (!dup) taken.getOrPut(p.videoId) { mutableListOf() } += p.playedAt
            !dup
        }
        if (fresh.isEmpty()) return 0
        _records.value = (_records.value + fresh).sortedByDescending { it.playedAt }.take(MAX_RECORDS)
        return fresh.size
    }

    /** How close two plays of one song are to count as the same play reported by two clocks. */
    const val NEAR_MS = 15 * 60_000L

    fun updateListened(playedAt: Long, listenedMs: Long) {
        _records.value = _records.value.map { if (it.playedAt == playedAt) it.copy(listenedMs = listenedMs) else it }
    }

    fun clear() {
        _records.value = emptyList()
    }

    /** Each track once, most recent listen first. */
    fun recents(list: List<PlayRecord>, limit: Int = 40): List<Song> =
        list.distinctBy { it.videoId }.take(limit).map { it.toSong() }

    fun replay(list: List<PlayRecord>, sinceMs: Long): ReplaySummary {
        val window = list.filter { it.playedAt >= sinceMs }
        val clock = java.util.Calendar.getInstance()
        val byDay = window.groupBy { r ->
            clock.timeInMillis = r.playedAt
            clock.set(java.util.Calendar.HOUR_OF_DAY, 0); clock.set(java.util.Calendar.MINUTE, 0)
            clock.set(java.util.Calendar.SECOND, 0); clock.set(java.util.Calendar.MILLISECOND, 0)
            clock.timeInMillis
        }.mapValues { (_, plays) -> plays.sumOf { it.listenedMs } }
        fun top(group: (PlayRecord) -> String?, title: (List<PlayRecord>) -> Pair<String, String>, songOf: Boolean): List<TopEntry> =
            window.groupBy { group(it) ?: "" }
                .filterKeys { it.isNotBlank() }
                .map { (key, plays) ->
                    val (t, s) = title(plays)
                    TopEntry(key, t, s, plays.first().thumbnailUrl, plays.size, plays.sumOf { it.listenedMs }, if (songOf) plays.first().toSong() else null)
                }
                .sortedWith(compareByDescending<TopEntry> { it.plays }.thenByDescending { it.listenedMs })
                .take(25)
        // Only listens made on this device: an imported listen has no time heard to compare with.
        val heard = window.filter { !it.fromAccount && it.listenedMs > 0 }.mapNotNull { r ->
            val length = r.durationText.durationMillis()
            length.takeIf { it > 0 }?.let { (r.listenedMs.toFloat() / it).coerceIn(0f, 1f) }
        }
        return ReplaySummary(
            completion = heard.takeIf { it.size >= 30 }?.average()?.toFloat(),
            totalPlays = window.size,
            listenedMs = window.sumOf { it.listenedMs },
            songCount = window.distinctBy { it.videoId }.size,
            artistCount = window.map { Wrapped.mainArtist(it.artist) }.filter { it.isNotBlank() }.distinct().size,
            albumCount = window.mapNotNull { it.albumName?.takeIf { a -> a.isNotBlank() } }.distinct().size,
            topSongs = top({ it.videoId }, { p -> p.first().title to p.first().artist }, songOf = true),
            topArtists = top({ Wrapped.mainArtist(it.artist) }, { p -> Wrapped.mainArtist(p.first().artist) to "" }, songOf = true),
            topAlbums = top({ it.albumName }, { p -> (p.first().albumName ?: "") to p.first().artist }, songOf = false),
            byHour = clock.let { c ->
                val hours = LongArray(24)
                window.forEach { r -> c.timeInMillis = r.playedAt; hours[c.get(java.util.Calendar.HOUR_OF_DAY)] += r.listenedMs }
                hours.toList()
            },
            byWeekday = clock.let { c ->
                val days = LongArray(7)
                // Calendar counts Sunday as 1; Monday first here.
                window.forEach { r -> c.timeInMillis = r.playedAt; days[(c.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7] += r.listenedMs }
                days.toList()
            },
            activeDays = byDay.size,
            biggestDay = byDay.maxByOrNull { it.value }?.toPair(),
        )
    }

    fun exportJson(): JsonElement = json.encodeToJsonElement(serializer, _records.value)

    fun importJson(element: JsonElement) {
        _records.value = json.decodeFromJsonElement(serializer, element).sortedByDescending { it.playedAt }.take(MAX_RECORDS)
    }
}
