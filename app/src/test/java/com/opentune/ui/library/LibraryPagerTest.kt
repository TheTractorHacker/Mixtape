package com.opentune.ui.library

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryPagerTest {
    /** A library of [n] names, A to Z by how the server compares them, with a log of what was asked for. */
    private class FakeLibrary(val names: List<String>) {
        val asked = mutableListOf<Pair<Int, Int>>()
        var failing = false
        suspend fun load(offset: Int, limit: Int): List<String> {
            yield()
            asked += offset to limit
            if (failing) throw java.io.IOException("down")
            return names.drop(offset).take(limit)
        }
    }

    private fun sortedNames(n: Int): List<String> {
        // Spread across the alphabet, in the server's (case-folded) order.
        val letters = ('a'..'z').toList()
        return (0 until n).map { i -> "${letters[i * 26 / n]}${"%05d".format(i)}" }
    }

    private fun CoroutineScope.pager(lib: FakeLibrary, count: Int?, pageSize: Int = 10) = LibraryPager(
        this, pageSize = pageSize, names = { it to null }, load = lib::load, count = count?.let { c -> { c } },
    )

    @Test fun lettersAndFolding() {
        assertEquals("B", AtoZ.letterOf("beatles"))
        assertEquals("E", AtoZ.letterOf("Édith Piaf"))
        assertEquals(AtoZ.OTHER, AtoZ.letterOf("50 Cent"))
        assertEquals(AtoZ.OTHER, AtoZ.letterOf(""))
        assertEquals("abce", AtoZ.fold("ABC_é"))
        assertEquals("I", AtoZ.letterOf("(Intro)"))
        assertEquals("O", AtoZ.letterOf("Ölund Stones"))
        assertEquals(27, AtoZ.LETTERS.size)
    }

    @Test fun findsWhichNameTheListIsSortedBy() {
        assertEquals(AtoZ.Field.NAME, AtoZ.fieldOf(listOf("Abba" to "abba", "Cher" to "cher", "The Beatles" to "beatles", "Toto" to "toto")))
        assertEquals(AtoZ.Field.SORT_NAME, AtoZ.fieldOf(listOf("Abba" to "abba", "The Beatles" to "beatles", "Cher" to "cher")))
        assertNull(AtoZ.fieldOf(listOf("Zed" to null, "Abba" to null, "Moby" to null, "Cher" to null)))
    }

    @Test fun jumpsToTheFirstNameAtOrAfterALetter() = runBlocking {
        val names = listOf("10cc", "abba", "adele", "beck", "moby", "muse", "zappa")
        val keyAt: suspend (Int) -> String? = { names.getOrNull(it) }
        assertEquals(0, AtoZ.firstAtOrAfter("#", names.size, keyAt))
        assertEquals(1, AtoZ.firstAtOrAfter("A", names.size, keyAt))
        assertEquals(4, AtoZ.firstAtOrAfter("M", names.size, keyAt))
        // No C: the first name after where it would be.
        assertEquals(4, AtoZ.firstAtOrAfter("C", names.size, keyAt))
        assertEquals(6, AtoZ.firstAtOrAfter("Z", names.size, keyAt))
        // Without the length, the end is found on the way.
        assertEquals(4, AtoZ.firstAtOrAfter("M", null, keyAt))
        assertEquals(7, AtoZ.firstAtOrAfter("Zz", null, keyAt))
    }

    @Test fun measuresAListByProbing() = runBlocking {
        for (n in listOf(0, 1, 2, 3, 7, 8, 100, 1234)) {
            var probes = 0
            assertEquals(n, AtoZ.sizeByProbing { probes++; it < n })
            assertTrue("$n took $probes probes", probes <= 2 * (32 - Integer.numberOfLeadingZeros(n + 1)) + 2)
        }
    }

    @Test fun readsOnlyThePagesAskedFor() = runBlocking {
        val lib = FakeLibrary(sortedNames(5000))
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = 5000, pageSize = 100)
        p.start()
        p.ensure(0)?.join()
        while (p.state.value.total == null) yield()
        assertEquals(5000, p.state.value.size)
        assertEquals("a00000", p.state.value[0])
        assertNull(p.state.value[4321])
        p.ensure(4321)?.join()
        assertEquals(sortedNames(5000)[4321], p.state.value[4321])
        assertEquals(listOf(0 to 100, 4300 to 100), lib.asked)
        // Asking again doesn't read it twice.
        assertNull(p.ensure(4350))
        p.close()
    }

    @Test fun withoutACountPagesFollowToTheEnd() = runBlocking {
        val lib = FakeLibrary(sortedNames(25))
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = null)
        p.ensure(0)?.join()
        assertFalse(p.state.value.complete)
        assertEquals(10, p.state.value.size)
        p.ensure(10)?.join()
        p.ensure(20)?.join()
        assertTrue(p.state.value.complete)
        assertEquals(25, p.state.value.size)
        p.close()
    }

    @Test fun aFailedPageIsTriedAgainOnRetry() = runBlocking {
        val lib = FakeLibrary(sortedNames(30))
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = null)
        lib.failing = true
        p.ensure(0)?.join()
        assertEquals("down", p.state.value.error)
        assertTrue(p.state.value.pages.isEmpty())
        // Not asked again by scrolling, only by Try again.
        assertNull(p.ensure(0))
        lib.failing = false
        p.retry()
        while (p.state.value.pages.isEmpty()) yield()
        assertNull(p.state.value.error)
        assertEquals("a00000", p.state.value[0])
        p.close()
    }

    /** The server away when the page opens: neither the count nor the length can be had, and Try again still works. */
    @Test fun tryAgainWorksAfterTheServerWasAwayAtTheStart() = runBlocking {
        val lib = FakeLibrary(sortedNames(30))
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = LibraryPager<String>(scope, pageSize = 10, names = { it to null }, load = lib::load, count = { null })
        lib.failing = true
        p.start()
        while (p.state.value.error == null) yield()
        // Let the attempt to work out the length fail too.
        repeat(50) { yield() }
        lib.failing = false
        p.retry()
        while (p.state.value.pages.isEmpty() || p.state.value.total == null) yield()
        assertNull(p.state.value.error)
        assertEquals("a00000", p.state.value[0])
        assertEquals(30, p.state.value.total)
        p.close()
    }

    @Test fun jumpsWithoutReadingEverythingBefore() = runBlocking {
        val all = sortedNames(5000)
        val lib = FakeLibrary(all)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = 5000, pageSize = 100)
        p.ensure(0)?.join()
        p.start()
        while (p.state.value.total == null) yield()
        val at = p.indexOf("M")!!
        assertEquals(all.indexOfFirst { it >= "m" }, at)
        // Halving 5000 rows: a handful of one-row reads, nowhere near the 50 pages before it.
        assertTrue(lib.asked.size < 20)
        p.close()
    }

    @Test fun jumpsWhenTheServerCantCount() = runBlocking {
        val all = sortedNames(777)
        val lib = FakeLibrary(all)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = null, pageSize = 100)
        p.ensure(0)?.join()
        assertEquals(all.indexOfFirst { it >= "q" }, p.indexOf("Q"))
        assertEquals(777, p.state.value.total)
        // Past the last name: the last row.
        assertEquals(776, p.indexOf("Zz"))
        p.close()
    }

    @Test fun aTappedSongPlaysOnWithTheRowsAroundIt() = runBlocking {
        val lib = FakeLibrary(sortedNames(1000))
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = 1000, pageSize = 100)
        p.ensure(0)?.join(); p.ensure(100)?.join(); p.ensure(300)?.join()
        val (rows, at) = p.around(120, before = 50, after = 300)
        // Rows 70..199 are read without a gap: the queue stops where the list wasn't read.
        assertEquals(50, at)
        assertEquals(130, rows.size)
        assertEquals(sortedNames(1000)[120], rows[at])
        p.close()
    }

    @Test fun aShortPageEndsTheListEvenIfTheCountWasMore() = runBlocking {
        val lib = FakeLibrary(sortedNames(15))
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = 40)
        p.start()
        p.ensure(10)?.join()
        while (p.state.value.pages.size < 2) yield()
        assertEquals(15, p.state.value.size)
        p.close()
    }

    @Test fun theQueueIsReadBeforeItPlays() = runBlocking {
        val lib = FakeLibrary(sortedNames(1000))
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val p = scope.pager(lib, count = 1000, pageSize = 100)
        p.ensure(0)?.join()
        p.fill(0, 300)
        assertEquals(301, p.around(0).first.size)
        p.ensure(600)?.join()
        p.fill(550, 900)
        val (rows, at) = p.around(600)
        assertEquals(50, at)
        assertEquals(351, rows.size)
        p.close()
    }

    @Test fun probingStopsOnAServerThatNeverRunsOut() = runBlocking {
        var asked = 0
        AtoZ.sizeByProbing { asked++; true }
        assertTrue(asked < 100)
    }
}
