package com.zirakusa.walkie

import com.zirakusa.walkie.net.Finder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class FinderTest {
    private val calm = { 0.0 }

    @Test fun itAsksOnePhoneAtATimeAndTriesAgainLater() {
        val f = Finder(calm); f.clear(0)
        f.found("a", "z", "a", 0); f.found("b", "z", "a", 0)
        assertEquals("a", f.next(0)); assertNull("one at a time", f.next(1000))
        f.failed("a", 1000)
        assertEquals("b", f.next(1000)); f.connected("b")
        assertNull(f.next(1900)); assertEquals("a", f.next(2000))
        f.connected("a"); assertNull(f.next(100_000))
    }

    @Test fun aRequestWithoutAnswerIsNotWaitedForForever() {
        val f = Finder(calm); f.clear(0); f.found("a", "z", "a", 0)
        assertEquals("a", f.next(0)); assertNull(f.next(Finder.PATIENCE_MS - 1))
        assertNull(f.next(Finder.PATIENCE_MS)); assertEquals("a", f.next(Finder.PATIENCE_MS + 1000))
    }

    @Test fun whenTheOtherAsksFirstItDoesNotAskToo() {
        val f = Finder(calm); f.clear(0); f.found("a", "z", "a", 0)
        f.starting("a", 0); assertNull(f.next(500)); f.connected("a"); assertNull(f.next(60_000))
    }

    @Test fun aDroppedPhoneIsAskedAgainOnlyIfItIsStillAround() {
        val f = Finder(calm); f.clear(0)
        for (id in listOf("a", "b")) { f.found(id, "z", "a", 0); f.next(0); f.connected(id) }
        f.lost("b"); f.dropped("a", 1000); f.dropped("b", 1000)
        assertNull(f.next(1500)); assertEquals("a", f.next(2000)); f.connected("a"); assertNull(f.next(90_000))
    }

    @Test fun aGoneOrImpossiblePhoneIsLeftAlone() {
        val f = Finder(calm); f.clear(0); f.found("a", "z", "a", 0); f.lost("a"); assertNull(f.next(0))
        f.found("b", "z", "a", 0); var t = 0L; var asked = 0
        while (t < 600_000) { f.next(t)?.let { asked++; f.failed(it, t) }; t += 500 }
        assertEquals(Finder.MAX_TRIES, asked)
        assertTrue("then the search starts afresh", f.stale(t)); f.restart(t); assertFalse(f.stale(t))
    }

    @Test fun nobodyInSightRestartsTheSearchButNotWithSomeoneConnected() {
        val f = Finder(calm); f.clear(0)
        assertFalse(f.stale(Finder.STALE_MS - 1)); assertTrue(f.stale(Finder.STALE_MS))
        f.starting("x", 0); f.connected("x"); assertFalse(f.stale(500_000))
    }

    /** [n] phones that see each other at once; a request that crosses another of the same pair within 1 s ruins both. */
    private fun everyoneJoins(n: Int, seed: Long, name: (Int) -> String): Long? {
        val r = Random(seed)
        val phones = List(n) { Finder(r::nextDouble).apply { clear(0) } }
        val joined = HashSet<Pair<Int, Int>>()
        val going = HashMap<Pair<Int, Int>, Long>() // who asks whom, since when
        for (a in 0 until n) for (b in 0 until n) if (a != b) phones[a].found("$b", name(a), name(b), 0)
        for (t in 0..120_000L step 100) {
            for ((ask, at) in going.toMap()) {
                val (a, b) = ask
                if (ask !in going) continue
                val back = b to a
                if (back in going) { going -= ask; going -= back; phones[a].failed("$b", t); phones[b].failed("$a", t) }
                else if (t - at >= 1000) { going -= ask; joined += minOf(a, b) to maxOf(a, b); phones[a].connected("$b"); phones[b].connected("$a") }
            }
            // Each phone looks once a second, at its own moment.
            for (a in 0 until n) if ((t + a * 300) % 1000 == 0L) phones[a].next(t)?.let { going[a to it.toInt()] = t }
            if (joined.size == n * (n - 1) / 2) return t
        }
        return null
    }

    /** Known names: connected in seconds. Equal names (two phones of one model): chance, a little slower. */
    @Test fun phonesThatFindEachOtherAtOnceEndUpConnected() {
        for ((same, limit) in listOf(false to 8_000L, true to 120_000L)) for (n in 2..5) {
            val times = (1..300L).map { everyoneJoins(n, it) { p -> if (same) "Pixel" else "Phone $p" } }
            assertTrue("$n phones", times.all { it != null })
            val sorted = times.map { it!! }.sorted()
            println("JUNTOS $n ${if (same) "iguales" else "distintos"}: mediana ${sorted[150]} ms, 95 % ${sorted[285]} ms, peor ${sorted.last()} ms")
            assertTrue("$n phones: ${sorted.last()} ms", sorted.last() <= limit)
        }
    }

    @Test fun theSecondPhoneStepsInWhenTheFirstDoesNot() {
        val f = Finder(calm); f.clear(0); f.found("a", "a", "z", 0)
        assertNull(f.next(Finder.YIELD_MS - 1)); assertEquals("a", f.next(Finder.YIELD_MS))
    }
}
