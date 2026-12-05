package com.opentune.data.history

import java.util.Calendar
import java.util.TimeZone

/**
 * What the phone has learned from the listening history, in plain numbers: how much there is, where it came
 * from, and which songs and artists rank highest and why. It uses the same weighting as Home's Speed dial
 * ([SpeedDial.tasteWeight]), so what this page shows is what Home is going by. Everything is worked out
 * here on the device, from the history stored here; nothing is sent anywhere.
 */
object TasteReport {
    data class Ranked(
        val title: String,
        val subtitle: String,
        val plays: Int,
        val firstAt: Long,
        val lastAt: Long,
        val hearted: Boolean,
        val score: Double,
        val zone: TimeZone = TimeZone.getDefault(),
    ) {
        /** "31 plays · 2022 to 2024 · hearted" */
        fun reason(): String {
            val a = yearOf(firstAt, zone); val b = yearOf(lastAt, zone)
            return listOfNotNull(
                if (plays == 1) "1 play" else "$plays plays",
                if (a == b) "$a" else "$a to $b",
                if (hearted) "hearted" else null,
            ).joinToString(" · ")
        }
    }

    data class Report(
        val totalPlays: Int,
        /** Plays brought in from another service's history (a YouTube Music export). */
        val importedPlays: Int,
        val songCount: Int,
        val artistCount: Int,
        val firstAt: Long?,
        val lastAt: Long?,
        val listenedMs: Long,
        val topSongs: List<Ranked>,
        val topArtists: List<Ranked>,
        /** Plays per year, oldest first. */
        val byYear: List<Pair<Int, Int>>,
        /** The hour of the day (0-23) and the day of the week (Calendar.MONDAY…) you listen most. */
        val peakHour: Int?,
        val peakWeekday: Int?,
        /** Of the listens that recorded how long they lasted, the share cut short. */
        val skippedShare: Double,
    ) {
        val isEmpty get() = totalPlays == 0
    }

    private fun yearOf(at: Long, zone: TimeZone): Int =
        Calendar.getInstance(zone).apply { timeInMillis = at }.get(Calendar.YEAR)

    fun build(
        records: List<PlayRecord>,
        liked: Set<String> = emptySet(),
        now: Long = System.currentTimeMillis(),
        zone: TimeZone = TimeZone.getDefault(),
        top: Int = 10,
    ): Report {
        if (records.isEmpty()) return Report(0, 0, 0, 0, null, null, 0, emptyList(), emptyList(), emptyList(), null, null, 0.0)
        val cal = Calendar.getInstance(zone)
        val counted = records.filterNot(SpeedDial::isSkip)

        class Tally(val title: String, val subtitle: String, val hearted: Boolean) {
            var plays = 0; var score = 0.0; var first = Long.MAX_VALUE; var last = 0L
            fun add(at: Long) { plays++; score += SpeedDial.tasteWeight(at, now); if (at < first) first = at; if (at > last) last = at }
        }
        val songs = LinkedHashMap<String, Tally>()
        val artists = LinkedHashMap<String, Tally>()
        for (r in counted) {
            songs.getOrPut(r.videoId) { Tally(r.title, r.artist, r.videoId in liked) }.add(r.playedAt)
            if (r.artist.isNotBlank()) artists.getOrPut(r.artist.lowercase()) { Tally(r.artist, "", false) }.add(r.playedAt)
        }
        fun ranked(m: Map<String, Tally>, heartBonus: Boolean) = m.values
            .map { t -> Ranked(t.title, t.subtitle, t.plays, t.first, t.last, t.hearted, t.score + if (heartBonus && t.hearted) SpeedDial.LIKED_POINTS else 0.0, zone) }
            .sortedWith(compareByDescending<Ranked> { it.score }.thenByDescending { it.lastAt })
            .take(top)

        val byHour = IntArray(24); val byDay = IntArray(8)
        for (r in counted) {
            cal.timeInMillis = r.playedAt
            byHour[cal.get(Calendar.HOUR_OF_DAY)]++; byDay[cal.get(Calendar.DAY_OF_WEEK)]++
        }
        val timed = records.count { it.listenedMs > 0 }
        return Report(
            totalPlays = counted.size,
            importedPlays = counted.count { it.fromAccount },
            songCount = songs.size,
            artistCount = artists.size,
            firstAt = counted.minOfOrNull { it.playedAt },
            lastAt = counted.maxOfOrNull { it.playedAt },
            listenedMs = counted.sumOf { it.listenedMs },
            topSongs = ranked(songs, heartBonus = true),
            topArtists = ranked(artists, heartBonus = false),
            byYear = counted.groupingBy { yearOf(it.playedAt, zone) }.eachCount().toSortedMap().map { it.key to it.value },
            peakHour = byHour.indices.maxByOrNull { byHour[it] }?.takeIf { byHour[it] > 0 },
            peakWeekday = (1..7).maxByOrNull { byDay[it] }?.takeIf { byDay[it] > 0 },
            skippedShare = if (timed == 0) 0.0 else records.count(SpeedDial::isSkip).toDouble() / timed,
        )
    }
}
