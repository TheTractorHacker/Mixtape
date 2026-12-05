package com.opentune.data.ma

import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Reads a Google Takeout export of YouTube Music, entirely on the phone (nothing is uploaded anywhere):
 *  - `watch-history.json` or `watch-history.html` (Takeout's default): what was played, with the time;
 *  - the music library's songs CSV: the songs saved in the library.
 * Playlist and like files in a Takeout hold only YouTube video ids, no titles, so they can't be matched
 * to your own music without asking YouTube; for those, sign in to YouTube Music inside Music Assistant.
 */
object YouTubeTakeout {
    /** A song as the export names it, and when it was played (history only). */
    data class Entry(val title: String, val artist: String, val playedAt: Long? = null)

    /** [sawHistoryFile] is true when the export held a watch-history file, even if no music plays were found in it. */
    data class Result(val history: List<Entry>, val library: List<Entry>, val sawHistoryFile: Boolean = false) {
        val isEmpty get() = history.isEmpty() && library.isEmpty()
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** [input] is the Takeout .zip, or a single watch-history.json / library songs .csv. */
    fun read(input: InputStream, name: String?, onProgress: (bytesRead: Long, note: String) -> Unit = { _, _ -> }): Result {
        val lower = name?.lowercase().orEmpty()
        val counted = object : java.io.FilterInputStream(input) {
            var total = 0L
            var last = 0L
            override fun read(): Int = super.read().also { if (it >= 0) tick(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) tick(it.toLong()) }
            override fun skip(n: Long): Long = super.skip(n).also { if (it > 0) tick(it) }
            fun tick(n: Long) { total += n; if (total - last >= 512 * 1024) { last = total; onProgress(total, note) } }
            var note = "Reading the file"
        }
        val input = counted
        return when {
            lower.endsWith(".json") -> Result(parseHistory(input.readBytes().decodeToString()), emptyList(), sawHistoryFile = true)
            lower.endsWith(".html") || lower.endsWith(".htm") -> Result(parseHistoryHtml(input.reader(Charsets.UTF_8)), emptyList(), sawHistoryFile = true)
            lower.endsWith(".csv") -> Result(emptyList(), parseLibrary(input.readBytes().decodeToString()))
            else -> readZip(input) { counted.note = it; onProgress(counted.total, it) }
        }.also { onProgress(counted.total, "Done reading") }
    }

    private fun readZip(input: InputStream, note: (String) -> Unit = {}): Result {
        val history = ArrayList<Entry>(); val library = ArrayList<Entry>(); var sawHistory = false
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name.lowercase()
                if (!entry.isDirectory) note(if (path.endsWith("watch-history.json") || path.endsWith("watch-history.html") || path.endsWith(".csv")) "Reading ${path.substringAfterLast('/')}" else "Skipping ${path.substringAfterLast('/')}")
                when {
                    entry.isDirectory -> Unit
                    path.endsWith("watch-history.json") -> { sawHistory = true; history += parseHistory(zip.readBytes().decodeToString()) }
                    // The HTML history can be tens of MB: scan it as a stream instead of holding it as one string.
                    path.endsWith("watch-history.html") -> { sawHistory = true; history += parseHistoryHtml(zip.reader(Charsets.UTF_8)) }
                    path.endsWith(".csv") && ("library songs" in path || "library-songs" in path) -> library += parseLibrary(zip.readBytes().decodeToString())
                }
            }
        }
        return Result(history, library, sawHistory)
    }

    /** Only YouTube Music plays count: a watched video isn't a song. */
    internal fun parseHistory(text: String): List<Entry> {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonArray ?: return emptyList()
        return root.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val music = o["header"].str() == "YouTube Music" || o["titleUrl"].str()?.contains("music.youtube.com") == true
            if (!music) return@mapNotNull null
            // "Watched <song>" is a play; "Viewed <page>" is just a visit.
            val title = o["title"].str()?.takeIf { it.startsWith("Watched ") }?.removePrefix("Watched ")?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("http") } ?: return@mapNotNull null
            val artist = ((o["subtitles"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("name").str()?.removeSuffix(" - Topic")?.trim().orEmpty()
            Entry(title, artist, o["time"].str()?.let(::millisOf))
        }
    }

    private val cell = Regex("""content-cell mdl-cell mdl-cell--6-col mdl-typography--body-1">(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
    private val link = Regex("""<a href="([^"]*)">(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val tag = Regex("<[^>]*>")

    /**
     * Takeout's default history format. Each play is a block like
     * `Watched&nbsp;<a href="https://music.youtube.com/watch?v=ID">Song</a><br><a href="…/channel/UC…">Artist - Topic</a><br>Dec 3, 2026, 9:01:41 PM CST<br>`.
     * Read as a stream and cut cell by cell so a very large file doesn't have to fit in memory as one string.
     */
    internal fun parseHistoryHtml(reader: java.io.Reader): List<Entry> {
        val out = ArrayList<Entry>()
        val buf = StringBuilder(); val chunk = CharArray(64 * 1024)
        while (true) {
            val n = reader.read(chunk)
            if (n > 0) buf.append(chunk, 0, n)
            var end = 0
            for (m in cell.findAll(buf)) { parseHtmlCell(m.groupValues[1])?.let(out::add); end = m.range.last + 1 }
            if (end > 0) buf.delete(0, end)
            else if (buf.length > 1_000_000) buf.delete(0, buf.length - 100_000) // no cell in sight (a non-history file): don't grow forever
            if (n < 0) break
        }
        return out
    }

    private fun parseHtmlCell(h: String): Entry? {
        // "Watched" is a play; "Viewed", "Played" and "Used" are visits and other activity.
        if (!h.startsWith("Watched")) return null
        val links = link.findAll(h).toList()
        val first = links.firstOrNull() ?: return null
        if ("music.youtube.com" !in first.groupValues[1]) return null
        val title = unescape(first.groupValues[2]).trim()
        // A deleted video shows its own address as the title and has no channel link.
        if (title.isEmpty() || title.startsWith("http")) return null
        val artist = links.getOrNull(1)?.let { unescape(it.groupValues[2]).removeSuffix(" - Topic").trim() }.orEmpty()
        val time = tag.replace(h.substringAfterLast("<br>", "").ifEmpty { h.substringBeforeLast("<br>", "").substringAfterLast("<br>") }, "")
        return Entry(title, artist, htmlMillis(time))
    }

    private fun unescape(s: String): String = tag.replace(s, "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'").replace("&nbsp;", " ")
        .let { Regex("&#(\\d+);").replace(it) { m -> m.groupValues[1].toIntOrNull()?.let { c -> String(Character.toChars(c)) } ?: m.value } }

    private val htmlTime = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm:ss a", java.util.Locale.ENGLISH)
    private val zones = mapOf("UTC" to 0, "GMT" to 0, "EST" to -5, "EDT" to -4, "CST" to -6, "CDT" to -5, "MST" to -7, "MDT" to -6, "PST" to -8, "PDT" to -7)

    /** `Dec 3, 2026, 9:01:41 PM CST`, with a no-break space before PM. The export names the zone only by its abbreviation. */
    internal fun htmlMillis(raw: String): Long? {
        val t = raw.replace('\u00a0', ' ').replace('\u202f', ' ').trim()
        val zone = t.substringAfterLast(' ')
        val offset = zones[zone] ?: return null
        return runCatching {
            java.time.LocalDateTime.parse(t.removeSuffix(zone).trim(), htmlTime).toInstant(java.time.ZoneOffset.ofHours(offset)).toEpochMilli()
        }.getOrNull()
    }

    /** Songs saved in the library: the title and first artist columns, found by their headings. */
    internal fun parseLibrary(text: String): List<Entry> {
        val rows = csv(text)
        val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return emptyList()
        val title = head.indexOfFirst { it.contains("song title") || it == "title" || it == "song" }.takeIf { it >= 0 } ?: return emptyList()
        val artist = head.indexOfFirst { it.startsWith("artist name 1") || it == "artist" || it.startsWith("artist") }
        return rows.drop(1).mapNotNull { r ->
            val t = r.getOrNull(title)?.trim().orEmpty()
            if (t.isEmpty()) null else Entry(t, r.getOrNull(artist)?.trim().orEmpty())
        }
    }

    /** CSV with quoted fields, doubled quotes and newlines inside quotes. */
    internal fun csv(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>(); var row = ArrayList<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
        val t = text.removePrefix("﻿")
        while (i < t.length) {
            val c = t[i]
            when {
                quoted && c == '"' && t.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row.add(cell.toString()); cell.setLength(0) }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && t.getOrNull(i + 1) == '\n') i++
                    row.add(cell.toString()); cell.setLength(0)
                    if (row.any { it.isNotEmpty() }) rows.add(row)
                    row = ArrayList()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); if (row.any { it.isNotEmpty() }) rows.add(row) }
        return rows
    }

    private fun millisOf(iso: String): Long? = runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrNull()
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
}
