package com.opentune.data.ma

import java.text.Normalizer

/**
 * Forgiving search for a misspelt word: "downtwn" or "lil pepp" are matched against the words in the
 * artist, album and playlist names of your own library, so the search can be run again with the spelling
 * Music Assistant knows. Entirely local; nothing is sent anywhere but to your own server.
 */
object SearchSpell {
    /** The words and whole names of a library, already [normalize]d. */
    class Vocabulary(names: List<String>) {
        val names: List<String> = names.map(::normalize).filter { it.isNotEmpty() }.distinct()
        val words: Map<String, Int> = HashMap<String, Int>().also { m ->
            this.names.forEach { n -> n.split(' ').filter { it.length >= 2 }.forEach { m[it] = (m[it] ?: 0) + 1 } }
        }
    }

    /** Lower case, accents removed, anything but letters and digits turned into single spaces. */
    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    /** Edits (insert, delete, change, swap two neighbours) between two words. */
    fun distance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev2 = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var d = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d = minOf(d, prev2[j - 2] + 1)
                cur[j] = d
            }
            val t = prev2; prev2 = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** How many edits a word of this length may be away from the one meant. */
    private fun allowed(length: Int) = when {
        length <= 3 -> 0
        length <= 5 -> 1
        length <= 9 -> 2
        else -> 3
    }

    /** The query with each unknown word replaced by its closest known one, or null when nothing was fixed. */
    fun correct(query: String, vocab: Vocabulary): String? {
        val tokens = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        var changed = false
        val fixed = tokens.mapIndexed { index, token ->
            // Known words and very short ones are left alone.
            if (vocab.words.containsKey(token) || allowed(token.length) == 0) return@mapIndexed token
            val limit = allowed(token.length)
            var best: String? = null
            var bestDistance = Int.MAX_VALUE
            for ((word, count) in vocab.words) {
                if (kotlin.math.abs(word.length - token.length) > limit) continue
                val d = distance(token, word)
                if (d > limit) continue
                val better = d < bestDistance ||
                    (d == bestDistance && best != null && (word.first() == token.first()) && best!!.first() != token.first()) ||
                    (d == bestDistance && best != null && word.first() == best!!.first() && count > (vocab.words[best!!] ?: 0))
                if (better) { best = word; bestDistance = d }
            }
            if (best != null) { changed = true; best!! } else token
        }
        if (changed) return fixed.joinToString(" ")
        // No single word was off, but the whole phrase may be a name spelt differently.
        val whole = tokens.joinToString(" ")
        if (whole.length < 5) return null
        val limit = allowed(whole.length).coerceAtLeast(1)
        return vocab.names.filter { kotlin.math.abs(it.length - whole.length) <= limit }
            .map { it to distance(whole, it) }
            .filter { it.second in 1..limit }
            .minByOrNull { it.second }?.first
    }
}
