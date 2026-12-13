package com.opentune.data.ma

import com.opentune.data.DebugLog as Log
import com.opentune.data.model.Song
import com.opentune.data.reco.DiscoveryTaste
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What plays on after a Music Assistant queue runs out. A random pick from the library only ever plays what the
 * listener already owns, so part of it (the tuning chat's "adventure" level) is new music: songs similar to the
 * current one, to artists they love and to the genres they like, asked of the streaming providers in Music
 * Assistant, kept apart from anything they've heard, skipped or told the chat to avoid.
 */
object MaDiscover {
    private const val TAG = "MaDiscover"
    private const val ASK_MS = 9_000L

    // What the platform knows about the listener's history and blocked songs; set when the app starts.
    /** Ids of every song heard before: new music is never one of these. */
    @Volatile var heardIds: () -> Set<String> = { emptySet() }
    /** Ids of songs played lately, kept out of the familiar picks. */
    @Volatile var recentIds: () -> Set<String> = { emptySet() }
    /** Songs the listener disliked or hid. */
    @Volatile var blocked: (Song) -> Boolean = { false }

    /** [count] songs to carry on with after [seed]: new and familiar mixed as the listener asked. */
    suspend fun radio(seed: Song, count: Int): List<Song> {
        val profile = DiscoveryTaste.profile.value
        val wantNew = (count * profile.adventure / 100.0).toInt().coerceIn(0, count)
        val fresh = if (wantNew > 0) runCatching { fresh(seed, wantNew, profile) }.onFailure { Log.w(TAG, "new music failed: ${it.message}") }.getOrDefault(emptyList()) else emptyList()
        val familiar = familiar(profile, count + 10)
        Log.d(TAG, "radio: wanted $wantNew new of $count, found ${fresh.size} new and ${familiar.size} familiar")
        return mix(fresh, familiar, count)
    }

    /** New songs and familiar ones spread through the list in the proportion found, new ones first if familiar run short. */
    internal fun mix(fresh: List<Song>, familiar: List<Song>, count: Int): List<Song> {
        val out = ArrayList<Song>(count)
        var f = 0; var k = 0
        val newShare = if (fresh.isEmpty()) 0.0 else fresh.size.toDouble() / (fresh.size + familiar.size).coerceAtLeast(1)
        var owed = 0.0
        while (out.size < count && (f < fresh.size || k < familiar.size)) {
            owed += newShare
            if ((owed >= 1.0 && f < fresh.size) || k >= familiar.size) { out += fresh[f++]; owed -= 1.0 } else out += familiar[k++]
        }
        return out.distinctBy { it.videoId }
    }

    private fun profileAvoids(song: Song, avoid: List<String>) =
        avoid.any { a -> song.artist.contains(a, ignoreCase = true) || song.title.equals(a, ignoreCase = true) }

    private fun heard(): Set<String> = heardIds()

    private fun usable(song: Song, avoid: List<String>, heard: Set<String>) =
        MusicAssistant.isMa(song.videoId) && song.videoId !in heard && !blocked(song) && !profileAvoids(song, avoid)

    /** Songs from the library, without what was just played or the listener avoids. */
    private suspend fun familiar(profile: DiscoveryTaste.Profile, count: Int): List<Song> {
        val recent = recentIds()
        val loved = profile.loved.map { it.lowercase() }
        return MusicAssistant.randomTracks(count * 2)
            .filter { it.videoId !in recent && !blocked(it) && !profileAvoids(it, profile.avoid) }
            // The artists they love come up first, the rest in the order the server's shuffle gave.
            .sortedByDescending { s -> if (loved.any { s.artist.contains(it, ignoreCase = true) }) 1 else 0 }
            .take(count)
    }

    /** Songs from beyond the library: similar to the seed, to loved artists, and from playlists for the favoured genres. */
    private suspend fun fresh(seed: Song, want: Int, profile: DiscoveryTaste.Profile): List<Song> = coroutineScope {
        val heard = heard()
        val seeds = ArrayList<Song>()
        if (MusicAssistant.isMa(seed.videoId)) seeds += seed
        val lovedHits = profile.loved.shuffled().take(2).map { name ->
            async { withTimeoutOrNull(ASK_MS) { runCatching { MusicAssistant.search(name, 5).songs.firstOrNull { it.artist.contains(name, ignoreCase = true) } }.getOrNull() } }
        }.awaitAll().filterNotNull()
        seeds += lovedHits
        val similar = seeds.distinctBy { it.videoId }.map { s -> async { withTimeoutOrNull(ASK_MS) { runCatching { similarTo(s) }.getOrDefault(emptyList()) }.orEmpty() } }
        val genres = profile.genres.filterNot { g -> profile.avoid.any { it.equals(g, true) } }.shuffled().take(2).map { g ->
            async { withTimeoutOrNull(ASK_MS) { runCatching { fromGenre(g) }.getOrDefault(emptyList()) }.orEmpty() }
        }
        val pool = (similar + genres).awaitAll().flatten()
        val loved = profile.loved.map { it.lowercase() }
        pool.filter { usable(it, profile.avoid, heard) && !it.videoId.removePrefix(MusicAssistant.PREFIX).startsWith("library://") }
            .distinctBy { it.videoId }
            // One song an artist at a time, loved artists first, so a run of the seed's own artist doesn't take over.
            .groupBy { it.artist.lowercase() }.values.map { it.shuffled() }
            .sortedByDescending { l -> if (loved.any { l.first().artist.contains(it, ignoreCase = true) }) 1 else 0 }
            .flatMapIndexed { _, l -> l.take(2) }
            .shuffled()
            .take(want)
    }

    private suspend fun similarTo(song: Song): List<Song> {
        val u = MusicAssistant.parseUri(song.videoId) ?: return emptyList()
        return MusicAssistant.command("music/tracks/similar_tracks", buildJsonObject {
            put("item_id", u.itemId); put("provider_instance_id_or_domain", u.provider); put("limit", 40); put("allow_lookup", true)
        }).let { (it as? kotlinx.serialization.json.JsonArray).orEmpty() }.map(MusicAssistant::song)
    }

    /** A few songs from the first playlist the providers have for a genre or mood. */
    private suspend fun fromGenre(genre: String): List<Song> {
        val playlist = MusicAssistant.search("$genre mix", 5).playlists.firstOrNull() ?: return emptyList()
        return MusicAssistant.playlistTracks(playlist.browseId).shuffled().take(12)
    }

}

private fun kotlinx.serialization.json.JsonArray?.orEmpty() = this ?: kotlinx.serialization.json.JsonArray(emptyList())
