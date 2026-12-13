package com.opentune.data.ma

import com.opentune.data.history.History
import com.opentune.data.history.PlayRecord
import com.opentune.data.model.Song
import java.text.Normalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Brings a YouTube Music export ([YouTubeTakeout]) over by matching each song against your own Music Assistant
 * library: the listening history goes into this app's history (so Replay, Wrapped and the mixes know your taste),
 * and the saved library songs become favorites on the server. Songs Music Assistant can't find are counted, not guessed.
 */
object YouTubeImport {
    /** [stage] says what is happening now; [recent] the latest songs handled, newest last ("✓" found, "✗" not in Music Assistant). */
    data class Progress(val done: Int, val total: Int, val matched: Int, val stage: String = "Matching songs against your Music Assistant library", val recent: List<String> = emptyList())
    data class Outcome(val plays: Int, val historySongs: Int, val favorites: Int, val missing: List<String>) {
        val unmatchedSongs get() = missing.size
    }

    /** Songs looked up at most, most-played first, so a huge history stays quick. */
    private const val MAX_LOOKUPS = 2_500

    suspend fun run(data: YouTubeTakeout.Result, history: Boolean, favorites: Boolean, onProgress: (Progress) -> Unit): Outcome = withContext(Dispatchers.IO) {
        val wantedHistory = if (history) data.history else emptyList()
        val wantedLibrary = if (favorites) data.library else emptyList()
        // Each distinct song is looked up once: the most played first.
        val plays = (wantedHistory + wantedLibrary).groupingBy { key(it.title, it.artist) }.eachCount()
        val sample = (wantedHistory + wantedLibrary).associateBy { key(it.title, it.artist) }
        val ordered = plays.entries.sortedByDescending { it.value }.take(MAX_LOOKUPS).map { it.key }
        val found = HashMap<String, Song?>()
        var done = 0; var matched = 0
        val recent = ArrayDeque<String>()
        onProgress(Progress(0, ordered.size, 0, "Looking up ${ordered.size} songs in your Music Assistant library"))
        val gate = Semaphore(4)
        coroutineScope {
            ordered.map { k ->
                async {
                    val e = sample.getValue(k)
                    val song = gate.withPermit { runCatching { find(e.title, e.artist) }.getOrNull() }
                    synchronized(found) {
                        found[k] = song; done++; if (song != null) matched++
                        recent.addLast((if (song != null) "✓ " else "✗ ") + label(e.title, e.artist))
                        while (recent.size > 6) recent.removeFirst()
                        onProgress(Progress(done, ordered.size, matched, "Matching songs against your Music Assistant library", recent.toList()))
                    }
                }
            }.forEach { it.await() }
        }
        val now = System.currentTimeMillis()
        onProgress(Progress(done, ordered.size, matched, "Adding ${wantedHistory.size} plays to your history", recent.toList()))
        val records = wantedHistory.mapNotNull { e ->
            val s = found[key(e.title, e.artist)] ?: return@mapNotNull null
            PlayRecord(
                s.videoId, s.title, s.artist, s.thumbnailUrl, s.durationText, s.albumName,
                playedAt = e.playedAt ?: now, listenedMs = durationMs(s) ?: 180_000L, explicit = s.isExplicit, artistId = s.artistId, fromAccount = true,
            )
        }
        val added = History.addImported(records)
        // The server keeps the dated plays too, so they follow you to every device. It skips any it already has.
        if (records.isNotEmpty()) {
            onProgress(Progress(done, ordered.size, matched, "Sending ${records.size} plays to your Music Assistant history", recent.toList()))
            MusicAssistant.importPlayEvents(records.map { Triple(it.videoId, it.playedAt, (it.listenedMs / 1000).toInt()) })
            com.opentune.data.history.HistorySync.sync()
        }
        var hearts = 0
        val toHeart = wantedLibrary.map { found[key(it.title, it.artist)] }.filterNotNull().distinctBy { it.videoId }
        toHeart.forEachIndexed { i, s ->
            onProgress(Progress(i, toHeart.size, matched, "Hearting your saved songs on Music Assistant (${i + 1} of ${toHeart.size})", listOf("♥ " + label(s.title, s.artist))))
            if (runCatching { MusicAssistant.setFavorite(s.videoId, true) }.isSuccess) hearts++
        }
        if (hearts > 0) com.opentune.data.library.MaLikes.sync()
        Outcome(added, records.map { it.videoId }.distinct().size, hearts,
            ordered.filter { found[it] == null }.map { k -> sample.getValue(k).let { e -> label(e.title, e.artist) } })
    }

    private fun label(title: String, artist: String) = if (artist.isBlank()) title else "$title — $artist"

    private suspend fun find(title: String, artist: String): Song? {
        // Music Assistant searches names, so the title goes alone (cleaned of "(feat. …)"), then title and artist together.
        val plain = title.replace(Regex("""[(\[][^)\]]*[)\]]"""), " ").replace(Regex("(?i)\\s(feat|ft)\\.?\\s.*"), "").trim().ifEmpty { title }
        best(title, artist, MusicAssistant.search(plain, limit = 12).songs)?.let { return it }
        return if (artist.isBlank()) null else best(title, artist, MusicAssistant.search("$plain $artist", limit = 12).songs)
    }

    /** The result that is this song: same title (ignoring "(feat. …)" and punctuation), and a shared artist when one is known. */
    internal fun best(title: String, artist: String, candidates: List<Song>): Song? {
        val t = norm(title); val a = words(artist)
        return candidates.firstOrNull { c ->
            val ct = norm(c.title)
            val titleOk = ct == t || (t.length >= 6 && (ct.startsWith(t) || t.startsWith(ct)))
            val artistOk = a.isEmpty() || words(c.artist).any { it in a }
            titleOk && artistOk
        }
    }

    internal fun key(title: String, artist: String) = norm(title) + "|" + norm(artist)

    /** Lower case, accents and brackets removed, letters and digits only. */
    internal fun norm(s: String): String {
        val noBrackets = s.replace(Regex("""[(\[][^)\]]*[)\]]"""), " ").replace(Regex("""(?i)\b(feat|ft)\.?\b.*"""), " ")
        return Normalizer.normalize(noBrackets, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().filter { it.isLetterOrDigit() }
    }

    private fun words(artist: String): Set<String> =
        Normalizer.normalize(artist, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            .split(Regex("[^a-z0-9]+")).filter { it.length > 2 && it != "the" && it != "topic" }.toSet()

    private fun durationMs(s: Song): Long? = s.durationText?.split(":")?.mapNotNull { it.toLongOrNull() }?.fold(0L) { acc, n -> acc * 60 + n }?.times(1000)?.takeIf { it > 0 }
}
