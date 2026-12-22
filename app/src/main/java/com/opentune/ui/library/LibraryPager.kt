package com.opentune.ui.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Letters, keys and orders for the full A to Z lists of the library. */
internal object AtoZ {
    /** Everything that doesn't start with a letter: numbers, symbols, other alphabets. */
    const val OTHER = "#"
    val LETTERS: List<String> = listOf(OTHER) + ('A'..'Z').map(Char::toString)

    /**
     * A name as Music Assistant orders it ("search_name"): lower case, accents taken off, and only letters and
     * digits kept, so "(Intro)" sits with the Is and "Ölund" with the Os.
     */
    fun fold(s: String): String {
        val plain = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
        return buildString(plain.length) { for (c in plain) if (c.isLetterOrDigit()) append(c.lowercaseChar()) }
    }

    /** The letter a name is filed under: its first letter without accents, or [OTHER]. */
    fun letterOf(name: String): String {
        val upper = fold(name).firstOrNull()?.uppercaseChar() ?: return OTHER
        return if (upper in 'A'..'Z') upper.toString() else OTHER
    }

    /** Which of the two names a list is in order by. */
    enum class Field { NAME, SORT_NAME }

    /**
     * Which name the server put [rows] (name, sort name) in order by, so a letter can be found by halving the list.
     * Null when neither is in order: the list then has no letter jumping. A few out of place (accents) are allowed.
     */
    fun fieldOf(rows: List<Pair<String, String?>>): Field? {
        if (rows.size < 2) return Field.NAME
        fun inOrder(keys: List<String>): Double =
            keys.zipWithNext().count { (a, b) -> fold(a) <= fold(b) }.toDouble() / (keys.size - 1)
        val byName = inOrder(rows.map { it.first })
        val bySort = if (rows.all { it.second != null }) inOrder(rows.map { it.second!! }) else 0.0
        val best = maxOf(byName, bySort)
        if (best < 0.9) return null
        return if (bySort >= byName) Field.SORT_NAME else Field.NAME
    }

    fun keyOf(row: Pair<String, String?>, field: Field): String =
        if (field == Field.SORT_NAME) row.second ?: row.first else row.first

    /**
     * The first place in a list sorted by key whose key is at or after [letter] (so "M" finds the first M, or the first
     * name after where the Ms would be). [keyAt] gives the key at a place, or null past the end; [size] is the list's
     * length when known, else the end is found as it goes. May return the list's length when every name is before it.
     */
    suspend fun firstAtOrAfter(letter: String, size: Int?, keyAt: suspend (Int) -> String?): Int {
        if (letter == OTHER) return 0
        val target = fold(letter)
        suspend fun atOrAfter(i: Int): Boolean = keyAt(i)?.let { fold(it) >= target } ?: true
        var lo = 0
        var hi: Int
        if (size != null) {
            hi = size
        } else {
            // Doubling steps to somewhere at or past it, then halving.
            var probe = 0
            while (true) {
                if (atOrAfter(probe)) { hi = probe; break }
                lo = probe + 1
                probe = probe * 2 + 1
            }
        }
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (atOrAfter(mid)) hi = mid else lo = mid + 1
        }
        return lo
    }

    private const val MOST = 1 shl 20

    /** How long a list is that can only be asked whether there's anything at a place: doubling, then halving. */
    suspend fun sizeByProbing(exists: suspend (Int) -> Boolean): Int {
        if (!exists(0)) return 0
        var known = 0 // there is something here
        var probe = 1
        // Capped: a server that answers every place with a row would otherwise be asked for ever.
        while (probe < MOST && exists(probe)) { known = probe; probe = probe * 2 + 1 }
        var lo = known + 1
        var hi = probe // nothing here
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (exists(mid)) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

/**
 * A long list read from the server a page at a time, as it's scrolled to: only the pages looked at are asked for.
 * With the list's length known (from [count], or worked out), any page can be read first, so a jump to a letter
 * or a fling far down doesn't read everything before it. Without it, pages follow one another to the end.
 */
internal class LibraryPager<T>(
    parent: CoroutineScope,
    private val pageSize: Int = PAGE,
    /** A row's name and sort name, for letter jumping. */
    private val names: (T) -> Pair<String, String?>,
    private val load: suspend (offset: Int, limit: Int) -> List<T>,
    /** The list's length, or null when the server can't say (then it's worked out when needed). */
    private val count: (suspend () -> Int?)?,
    /** Something slower to add to a page once it shows, such as pictures for artists without one. */
    private val enrich: (suspend (List<T>) -> List<T>)? = null,
) {
    data class State<T>(
        val pages: Map<Int, List<T>> = emptyMap(),
        /** The whole list's length, once known. */
        val total: Int? = null,
        /** Pages that failed to load; [error] says why. */
        val failed: Set<Int> = emptySet(),
        val error: String? = null,
        val field: AtoZ.Field? = AtoZ.Field.NAME,
        val pageSize: Int = PAGE,
    ) {
        /** The rows read from the start without a gap. */
        private val contiguous: Int get() {
            var n = 0
            var p = 0
            while (true) {
                val page = pages[p] ?: return n
                n += page.size
                if (page.size < pageSize) return n
                p++
            }
        }

        /** Whether the end of the list is known (a short page tells it too). */
        val complete: Boolean get() = total != null

        /** How many rows the list shows: all of them once the length is known, else those read so far. */
        val size: Int get() = total ?: contiguous

        /** True before anything at all has come back. */
        val starting: Boolean get() = pages.isEmpty() && failed.isEmpty()

        operator fun get(index: Int): T? = pages[index / pageSize]?.getOrNull(index % pageSize)
    }

    // A supervisor, so one failed read (the server away for a moment) can't stop every later one, Try again included.
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val _state = MutableStateFlow(State<T>(pageSize = pageSize))
    val state: StateFlow<State<T>> = _state.asStateFlow()
    private val loading = HashMap<Int, Job>()
    private var sizing: Job? = null

    fun start() {
        ensure(0)
        measure()
    }

    /** Asks for the list's length (or works it out), so any page can be read first. Without it, pages simply follow on. */
    private fun measure() {
        if (count == null || _state.value.total != null) return
        scope.launch {
            val n = try { count.invoke() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (n != null) _state.update { if (it.total == null) it.copy(total = n) else it }
            else try { findSize() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    /** Reads the page holding [index], unless it's here, on its way, or failed (see [retry]). Returns its job, if any. */
    fun ensure(index: Int): Job? {
        if (index < 0) return null
        val page = index / pageSize
        val s = _state.value
        if (page in s.pages || page in s.failed) return null
        s.total?.let { if (index >= it) return null }
        loading[page]?.takeIf { it.isActive }?.let { return it }
        val job = scope.launch {
            try {
                val rows = load(page * pageSize, pageSize)
                _state.update { st ->
                    st.copy(
                        pages = st.pages + (page to rows),
                        failed = st.failed - page,
                        error = if ((st.failed - page).isEmpty()) null else st.error,
                        field = if (page == 0) AtoZ.fieldOf(rows.map(names)) else st.field,
                        // A short page is the end, whatever the count said.
                        total = if (rows.size < pageSize) page * pageSize + rows.size else st.total,
                    )
                }
                enrich?.let { more ->
                    val better = try { more(rows) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    if (better != null && better.size == rows.size) _state.update { st -> st.copy(pages = st.pages + (page to better)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(failed = it.failed + page, error = e.message ?: "Couldn't reach the server") }
            } finally {
                if (loading[page] === coroutineContext[Job]) loading.remove(page)
            }
        }
        loading[page] = job
        return job
    }

    /** Tries the pages that failed again. */
    fun retry() {
        val failed = _state.value.failed
        _state.update { it.copy(failed = emptySet(), error = null) }
        failed.forEach { ensure(it * pageSize) }
        if (_state.value.pages.isEmpty() && failed.isEmpty()) ensure(0)
        measure()
    }

    /** The key a row is filed under, read alone when its page isn't here. Null past the end. */
    private suspend fun keyAt(index: Int, field: AtoZ.Field): String? {
        val row = _state.value[index] ?: load(index, 1).firstOrNull() ?: return null
        return AtoZ.keyOf(names(row), field)
    }

    /** Where [letter] starts, as a place in the list (clamped to the last row), or null when the list can't jump. */
    suspend fun indexOf(letter: String): Int? {
        val field = _state.value.field ?: return null
        val total = _state.value.total ?: findSize()
        if (total == 0) return 0
        return AtoZ.firstAtOrAfter(letter, total) { keyAt(it, field) }.coerceAtMost(total - 1)
    }

    /** Works out the list's length when the server can't say, so any page can be read first. */
    private suspend fun findSize(): Int {
        _state.value.total?.let { return it }
        val job = sizing?.takeIf { it.isActive } ?: scope.launch {
            // Caught here: an escaped failure would end the app. Whoever waits learns of it below.
            val n = try {
                AtoZ.sizeByProbing { i -> _state.value[i] != null || load(i, 1).isNotEmpty() }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (n != null) _state.update { if (it.total == null) it.copy(total = n) else it }
        }.also { sizing = it }
        job.join()
        return _state.value.total ?: throw java.io.IOException("Couldn't reach the server")
    }

    /** Reads whatever isn't here yet from [from] to [to], in order, stopping at the end or at a page that fails. */
    suspend fun fill(from: Int, to: Int) {
        var page = from.coerceAtLeast(0) / pageSize
        while (page * pageSize <= to) {
            ensure(page * pageSize)?.join()
            val rows = _state.value.pages[page] ?: return
            if (rows.size < pageSize) return
            page++
        }
    }

    /**
     * The rows read around [index] without a gap, up to [before] ahead of it and [after] following, and where [index]
     * falls in them: what plays when a song in the list is tapped.
     */
    fun around(index: Int, before: Int = 50, after: Int = 300): Pair<List<T>, Int> {
        val s = _state.value
        var start = index
        while (start > 0 && index - start < before && s[start - 1] != null) start--
        val rows = ArrayList<T>()
        var i = start
        while (i - index <= after) { rows += s[i] ?: break; i++ }
        return rows to (index - start)
    }

    fun close() = scope.cancel()

    companion object {
        const val PAGE = 100
    }
}
