package com.opentune.data.reco

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A short chat that tunes recommendations: it asks how adventurous to be, which genres and artists to favour and
 * which to avoid, with tap answers, and afterwards takes plain requests ("more jazz", "no country", "surprise me").
 * No AI is involved: it reads a few phrasings and keeps the answers in [DiscoveryTaste].
 */
class TuneChat {
    data class Msg(val fromUser: Boolean, val text: String)
    enum class Step { ADVENTURE, GENRES, LOVED, AVOID, FREE }

    private val _messages = MutableStateFlow<List<Msg>>(emptyList())
    val messages: StateFlow<List<Msg>> = _messages.asStateFlow()
    private val _step = MutableStateFlow(Step.ADVENTURE)
    val step: StateFlow<Step> = _step.asStateFlow()

    init { start() }

    /** Tap answers offered for the current question. */
    fun quickReplies(): List<String> = when (_step.value) {
        Step.ADVENTURE -> listOf(MOSTLY_MINE, A_MIX, MOSTLY_NEW, SURPRISE)
        Step.GENRES -> GENRE_CHIPS + THATS_ALL
        Step.LOVED -> listOf(SKIP)
        Step.AVOID -> listOf(NOBODY)
        Step.FREE -> listOf(WHAT_KNOW, "More new music", "Less new music", START_OVER)
    }

    private fun bot(text: String) { _messages.value = _messages.value + Msg(false, text) }

    fun start() {
        _messages.value = emptyList()
        _step.value = Step.ADVENTURE
        bot("Hi, I'm your tuner. A few questions and your radio gets a lot smarter. You can change any of it later, just ask.")
        bot("How much new music do you want mixed in with what you already know?")
    }

    fun say(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        _messages.value = _messages.value + Msg(true, t)
        if (isStartOver(t)) { DiscoveryTaste.reset(); start(); return }
        when (_step.value) {
            Step.ADVENTURE -> adventure(t)
            Step.GENRES -> genres(t)
            Step.LOVED -> loved(t)
            Step.AVOID -> avoid(t)
            Step.FREE -> free(t)
        }
    }

    private fun adventure(t: String) {
        val level = when {
            t.equals(MOSTLY_MINE, true) -> 20
            t.equals(A_MIX, true) -> 50
            t.equals(MOSTLY_NEW, true) -> 80
            t.equals(SURPRISE, true) -> 90
            else -> Regex("""(\d{1,3})\s*%?""").find(t)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 }
                ?: when {
                    Regex("""new|surprise|adventur|discover""").containsMatchIn(t.lowercase()) -> 80
                    Regex("""mine|familiar|my own|stick|same""").containsMatchIn(t.lowercase()) -> 20
                    else -> null
                }
        }
        if (level == null) { bot("Pick one of the options, or give me a number from 0 to 100 for how much should be new."); return }
        DiscoveryTaste.update { it.copy(adventure = level) }
        _step.value = Step.GENRES
        bot("Got it: about $level% new. Which genres or moods do you like? Tap as many as you want, or type your own, then tap \"$THATS_ALL\".")
    }

    private fun genres(t: String) {
        if (t.equals(THATS_ALL, true) || t.equals(SKIP, true)) { toLoved(); return }
        val names = splitNames(t)
        DiscoveryTaste.update { p -> p.copy(genres = (p.genres + names).distinctBy { it.lowercase() }) }
        bot("Added ${names.joinToString(", ")}. Anything else? Or tap \"$THATS_ALL\".")
    }

    private fun toLoved() {
        _step.value = Step.LOVED
        bot("Which artists do you love? Type their names separated by commas, or skip.")
    }

    private fun loved(t: String) {
        if (!t.equals(SKIP, true)) {
            val names = splitNames(t)
            DiscoveryTaste.update { p -> p.copy(loved = (p.loved + names).distinctBy { it.lowercase() }) }
            bot("Noted: ${names.joinToString(", ")}.")
        }
        _step.value = Step.AVOID
        bot("Anyone, or any genre, I should keep away from?")
    }

    private fun avoid(t: String) {
        if (!t.equals(NOBODY, true) && !t.equals(SKIP, true)) {
            val names = splitNames(t)
            DiscoveryTaste.update { p -> p.copy(avoid = (p.avoid + names).distinctBy { it.lowercase() }, loved = p.loved.filterNot { l -> names.any { it.equals(l, true) } }) }
            bot("I'll steer clear of ${names.joinToString(", ")}." + genreCaveat(names))
        }
        DiscoveryTaste.update { it.copy(tuned = true) }
        _step.value = Step.FREE
        bot(summary())
        bot("That's it. Tell me anything else any time: \"more jazz\", \"no country\", \"surprise me\", \"less new music\" or \"start over\".")
    }

    private fun free(t: String) {
        val l = t.lowercase().trim()
        when {
            t.equals(WHAT_KNOW, true) || Regex("""what do you know|summary|show me|my settings""").containsMatchIn(l) -> bot(summary())
            Regex("""less new|fewer new|familiar|stick to|my own music""").containsMatchIn(l) -> shift(-20)
            Regex("""more new|surprise|adventur|discover|something new""").containsMatchIn(l) -> shift(+20)
            else -> {
                val avoidMatch = Regex("""^(?:no|avoid|skip|never|hate|dislike|less|stop playing|ban|keep away from)\s+(.+)""").find(l)
                val loveMatch = Regex("""^(?:more|love|like|add|play more|i like|i love|i want more)\s+(.+)""").find(l)
                when {
                    avoidMatch != null -> {
                        val names = splitNames(avoidMatch.groupValues[1])
                        DiscoveryTaste.update { p -> p.copy(avoid = (p.avoid + names).distinctBy { it.lowercase() }, loved = p.loved.filterNot { x -> names.any { it.equals(x, true) } }, genres = p.genres.filterNot { x -> names.any { it.equals(x, true) } }) }
                        bot("Done, I'll steer clear of ${names.joinToString(", ")}." + genreCaveat(names))
                    }
                    loveMatch != null -> {
                        val names = splitNames(loveMatch.groupValues[1])
                        val (gs, artists) = names.partition { n -> KNOWN_GENRES.any { it.equals(n, true) } }
                        DiscoveryTaste.update { p -> p.copy(genres = (p.genres + gs).distinctBy { it.lowercase() }, loved = (p.loved + artists).distinctBy { it.lowercase() }, avoid = p.avoid.filterNot { x -> names.any { it.equals(x, true) } }) }
                        bot("Got it, more of ${names.joinToString(", ")}.")
                    }
                    else -> bot("I didn't catch that. Try \"more jazz\", \"no country\", \"surprise me\" or \"what do you know about me\".")
                }
            }
        }
    }

    private fun shift(by: Int) {
        DiscoveryTaste.update { it.copy(adventure = (it.adventure + by).coerceIn(5, 95)) }
        bot("Okay, now about ${DiscoveryTaste.profile.value.adventure}% new.")
    }

    private fun summary(): String {
        val p = DiscoveryTaste.profile.value
        return buildString {
            append("Here's what I'm going on: about ${p.adventure}% new music")
            append(if (p.genres.isEmpty()) ", no favourite genres yet" else ", genres: ${p.genres.joinToString(", ")}")
            append(if (p.loved.isEmpty()) ", no favourite artists yet" else ", artists you love: ${p.loved.joinToString(", ")}")
            append(if (p.avoid.isEmpty()) ", nothing to avoid." else ", keeping away from ${p.avoid.joinToString(", ")}.")
        }
    }

    private fun genreCaveat(names: List<String>): String =
        if (names.any { n -> KNOWN_GENRES.any { it.equals(n, true) } }) " I can't always tell a song's genre, so a few might slip through." else ""

    private fun isStartOver(t: String) = t.equals(START_OVER, true) || Regex("""^(start over|reset|forget everything)$""", RegexOption.IGNORE_CASE).matches(t.trim())

    companion object {
        const val MOSTLY_MINE = "Mostly my own music"
        const val A_MIX = "A good mix"
        const val MOSTLY_NEW = "Mostly new music"
        const val SURPRISE = "Surprise me"
        const val THATS_ALL = "That's all"
        const val SKIP = "Skip"
        const val NOBODY = "Nobody"
        const val WHAT_KNOW = "What do you know about me?"
        const val START_OVER = "Start over"

        val KNOWN_GENRES = listOf(
            "rock", "pop", "hip hop", "rap", "r&b", "country", "jazz", "classical", "electronic", "edm", "house", "metal", "punk",
            "indie", "folk", "soul", "blues", "reggae", "latin", "k-pop", "lofi", "ambient", "funk", "disco", "gospel", "alternative",
        )
        val GENRE_CHIPS = listOf("Rock", "Pop", "Hip hop", "R&B", "Country", "Jazz", "Electronic", "Indie", "Metal", "Folk", "Soul", "Lofi")

        /** "a, b and c" as ["a", "b", "c"]. */
        fun splitNames(text: String): List<String> =
            text.split(',', ';', '\n').flatMap { it.split(Regex("""\s+and\s+""", RegexOption.IGNORE_CASE)) }
                .map { it.trim().trim('.', '!') }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    }
}
