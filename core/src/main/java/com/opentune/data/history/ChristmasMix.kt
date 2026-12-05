package com.opentune.data.history

import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.Song
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * A Christmas playlist for Home, made from the Christmas songs already in your Music Assistant library, in
 * the weeks around the holiday. It is built on the phone from your server's own search; nothing is uploaded
 * and nothing is written to Music Assistant.
 */
object ChristmasMix {
    private const val MIN_SONGS = 5
    private const val MAX_SONGS = 40

    /** What to ask the server for: its search matches titles, albums and artists, so these cast a wide net. */
    private val queries = listOf("christmas", "xmas", "noel", "santa", "jingle bells", "silent night", "winter wonderland", "sleigh", "holy night", "carol", "navidad", "let it snow")

    /** Words that make a song a Christmas song. Whole words only, so "Caroline" and "Santana" don't count. */
    private val words = Regex(
        "\\b(christmas|xmas|x-mas|noel|santa( claus)?|jingle bells?|silent night|winter wonderland|sleigh( ride)?|rudolph|reindeer|mistletoe|deck the halls|holy night|let it snow|little drummer boy|carols?|feliz navidad|snowman|frosty|nutcracker|wassail|yuletide|yule)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** From the first of December to the sixth of January. */
    fun inSeason(nowMs: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Boolean {
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        val month = cal.get(Calendar.MONTH)
        return month == Calendar.DECEMBER || (month == Calendar.JANUARY && cal.get(Calendar.DAY_OF_MONTH) <= 6)
    }

    /** The title or the album names it; the artist alone doesn't (Noel Gallagher isn't a Christmas song). */
    internal fun isChristmas(title: String, album: String?): Boolean =
        words.containsMatchIn(title) || (album != null && words.containsMatchIn(album))

    private var cached: Pair<Int, DailyMixes.Mix?>? = null

    /** The mix, or null out of season, with no server, or with fewer than a handful of Christmas songs. */
    suspend fun build(nowMs: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): DailyMixes.Mix? {
        if (!inSeason(nowMs, zone)) return null
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        val today = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        cached?.let { (day, mix) -> if (day == today && mix != null) return mix }
        val found: List<Song> = coroutineScope {
            queries.map { q -> async { runCatching { MusicAssistant.search(q, limit = 50).songs }.getOrDefault(emptyList()) } }.awaitAll().flatten()
        }
        val songs = found.filter { isChristmas(it.title, it.albumName) }.distinctBy { it.videoId }
        // Your own library first; a streaming service's copies only when the library has too few.
        val own = songs.filter { "library://" in it.videoId }
        val pool = if (own.size >= MIN_SONGS) own else songs
        if (pool.size < MIN_SONGS) return null
        val mix = DailyMixes.Mix(
            id = "christmas",
            title = "Christmas",
            subtitle = "From your library",
            songs = pool.shuffled(java.util.Random(today.toLong())).take(MAX_SONGS),
        )
        cached = today to mix
        return mix
    }
}
