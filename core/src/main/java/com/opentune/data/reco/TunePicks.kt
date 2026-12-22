package com.opentune.data.reco

import com.opentune.data.ma.MusicAssistant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** What the "Tune your music" screen offers to pick from: artists (with pictures) and genres. */
object TunePicks {
    data class Pick(val name: String, val image: String?)

    val GENRES = listOf(
        "Pop", "Rock", "Hip hop", "R&B", "Country", "Jazz", "Electronic", "Indie", "Metal", "Folk", "Soul", "Lofi",
        "Latin", "K-pop", "Classical", "Blues", "Reggae", "Punk", "Funk", "Gospel", "Alternative", "Ambient",
    )

    /** How much new music: the three choices and what each means in percent. */
    val ADVENTURE = listOf("Mostly mine" to 20, "A good mix" to 50, "Mostly new" to 80)

    /** The choice nearest to [percent]. */
    fun adventureLabel(percent: Int): String = ADVENTURE.minByOrNull { kotlin.math.abs(it.second - percent) }!!.first

    /** Artists to pick from: those the providers recommend, then others from the library, without repeats. */
    suspend fun artists(): List<Pick> = coroutineScope {
        val recommended = async { runCatching { MusicAssistant.home() }.getOrDefault(emptyList()) }
        val library = async {
            runCatching { MusicAssistant.artists(limit = 90, orderBy = "random") }
                .recoverCatching { MusicAssistant.artists(limit = 90) }.getOrDefault(emptyList())
        }
        val fromProviders = recommended.await().flatMap { it.items }
            .filter { it.browseId?.let { id -> MusicAssistant.parseUri(id)?.type } == "artist" }
            .map { Pick(it.title, it.thumbnailUrl) }
        val fromLibrary = library.await().map { Pick(it.title, it.thumbnailUrl) }
        (fromProviders + fromLibrary).filter { it.name.isNotBlank() }.distinctBy { it.name.lowercase() }
    }

    /** Artists matching [query], from the library and the providers. */
    suspend fun search(query: String): List<Pick> =
        MusicAssistant.search(query, 12).artists.map { Pick(it.title, it.thumbnailUrl) }.distinctBy { it.name.lowercase() }

    /** The library's own genres, or [GENRES] when it has none to give. */
    suspend fun genres(): List<String> = genreList(runCatching { MusicAssistant.genres() }.getOrDefault(emptyList()))

    fun genreList(library: List<String>): List<String> =
        library.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.ifEmpty { GENRES }

    /** Genre chips, with what was chosen earlier shown first if the list doesn't carry it. */
    fun withChosenGenres(list: List<String>, chosen: List<String>): List<String> =
        chosen.filter { c -> list.none { it.equals(c, true) } } + list

    /** How many artists and genres the listener has chosen, for the Done button. */
    fun pickCount(profile: DiscoveryTaste.Profile): Int = profile.loved.size + profile.genres.size

    /** Picks, with what is already chosen shown first even if the list doesn't carry it. */
    fun withChosen(list: List<Pick>, chosen: List<String>): List<Pick> {
        val known = list.map { it.name.lowercase() }.toSet()
        return chosen.filter { it.lowercase() !in known }.map { Pick(it, null) } + list
    }

    fun toggle(list: List<String>, name: String): List<String> =
        if (list.any { it.equals(name, true) }) list.filterNot { it.equals(name, true) } else list + name
}
