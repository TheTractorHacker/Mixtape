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
 *  - `watch-history.json`: what was played, with the time (the listening history);
 *  - the music library's songs CSV: the songs saved in the library.
 * Playlist and like files in a Takeout hold only YouTube video ids, no titles, so they can't be matched
 * to your own music without asking YouTube; for those, sign in to YouTube Music inside Music Assistant.
 */
object YouTubeTakeout {
    /** A song as the export names it, and when it was played (history only). */
    data class Entry(val title: String, val artist: String, val playedAt: Long? = null)

    data class Result(val history: List<Entry>, val library: List<Entry>) {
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
            lower.endsWith(".json") -> Result(parseHistory(input.readBytes().decodeToString()), emptyList())
            lower.endsWith(".csv") -> Result(emptyList(), parseLibrary(input.readBytes().decodeToString()))
            else -> readZip(input) { counted.note = it; onProgress(counted.total, it) }
        }.also { onProgress(counted.total, "Done reading") }
    }

    private fun readZip(input: InputStream, note: (String) -> Unit = {}): Result {
        val history = ArrayList<Entry>(); val library = ArrayList<Entry>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name.lowercase()
                if (!entry.isDirectory) note(if (path.endsWith("watch-history.json") || path.endsWith(".csv")) "Reading ${path.substringAfterLast('/')}" else "Skipping ${path.substringAfterLast('/')}")
                when {
                    entry.isDirectory -> Unit
                    path.endsWith("watch-history.json") -> history += parseHistory(zip.readBytes().decodeToString())
                    path.endsWith(".csv") && ("library songs" in path || "library-songs" in path) -> library += parseLibrary(zip.readBytes().decodeToString())
                }
            }
        }
        return Result(history, library)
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
