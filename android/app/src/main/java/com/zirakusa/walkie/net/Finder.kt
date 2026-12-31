package com.zirakusa.walkie.net

/**
 * Who to ask for a connection and when. Every phone on a channel finds the others and asks them, so two that find each
 * other at once ask at once and Nearby drops both requests. So one of the two goes first (the one whose name sorts
 * later) and the other only steps in if that did not work; with equal names chance decides. Each asks one phone at a
 * time, and again until it works or the phone is gone. Pure: the time comes from outside.
 */
class Finder(private val random: () -> Double = Math::random) {
    private class Seen(var at: Long, val turn: Turn, var tries: Int = 0, var here: Boolean = true)
    private enum class Turn { FIRST, SECOND, CHANCE }
    private val seen = LinkedHashMap<String, Seen>()
    private val joined = HashSet<String>()
    private var asking: String? = null
    private var askedAt = 0L
    private var quietSince = 0L

    /** The search (re)starts at [now]. Connected phones stay. */
    @Synchronized fun restart(now: Long) { seen.keys.retainAll(joined); asking = null; quietSince = now }
    @Synchronized fun clear(now: Long) { joined.clear(); restart(now) }

    @Synchronized fun found(id: String, mine: String, theirs: String, now: Long) {
        seen[id]?.let { it.here = true; return }
        val turn = when { mine > theirs -> Turn.FIRST; mine < theirs -> Turn.SECOND; else -> Turn.CHANCE }
        seen[id] = Seen(now + wait(turn, 0), turn)
    }

    private fun wait(turn: Turn, tries: Int): Long {
        val late = if (turn == Turn.CHANCE) tries - 4 else tries
        val base = if (late <= 0) 0 else (BASE_MS shl (late - 1)).coerceAtMost(LONGEST_MS)
        return base + when (turn) {
            Turn.FIRST -> random() * SOON_MS
            Turn.SECOND -> YIELD_MS + random() * SOON_MS
            Turn.CHANCE -> random() * CHANCE_MS
        }.toLong()
    }

    @Synchronized fun lost(id: String) { if (id in joined || id == asking) seen[id]?.here = false else seen.remove(id) }

    /** The phone to ask now, or null: nobody, not yet, or one request is still on its way. */
    @Synchronized fun next(now: Long): String? {
        asking?.let { if (now - askedAt < PATIENCE_MS) return null; failed(it, now) }
        val id = seen.entries.filter { it.key !in joined && it.value.at <= now }.minByOrNull { it.value.at }?.key ?: return null
        asking = id; askedAt = now
        return id
    }

    /** A connection with [id] is being set up, whoever asked: no need to ask as well. */
    @Synchronized fun starting(id: String, now: Long) { if (asking == null || asking == id) { asking = id; askedAt = now } else seen[id]?.at = now + PATIENCE_MS }

    @Synchronized fun connected(id: String) {
        joined += id
        seen.getOrPut(id) { Seen(0, Turn.CHANCE, here = false) }.tries = 0
        if (asking == id) asking = null
    }

    /** It did not work: again later, a little less often each time; after [MAX_TRIES], or if it left, no more. */
    @Synchronized fun failed(id: String, now: Long) {
        if (asking == id) asking = null
        val s = seen[id] ?: return
        if (++s.tries >= MAX_TRIES || !s.here) { seen.remove(id); return }
        s.at = now + wait(s.turn, s.tries)
    }

    /** Nearby no longer knows [id]. */
    @Synchronized fun forget(id: String) { if (asking == id) asking = null; seen.remove(id); joined -= id }

    /** It was connected and dropped. If it is still around it is asked again; if not, the search finds it. */
    @Synchronized fun dropped(id: String, now: Long) {
        joined -= id
        quietSince = now
        val s = seen[id] ?: return
        if (s.here) s.at = now + wait(s.turn, 1) else seen.remove(id)
    }

    /** Nobody connected nor in sight for a while: the search should start afresh (Android sometimes stops telling). */
    @Synchronized fun stale(now: Long) = joined.isEmpty() && asking == null && seen.isEmpty() && now - quietSince >= STALE_MS

    companion object {
        const val SOON_MS = 500L
        const val YIELD_MS = 6000L
        const val CHANCE_MS = 8000L
        const val BASE_MS = 1000L
        const val LONGEST_MS = 20_000L
        const val PATIENCE_MS = 15_000L
        const val STALE_MS = 60_000L
        const val MAX_TRIES = 10
    }
}

/** What is turned off on this phone and keeps the radio from finding anyone. */
enum class Off(val code: String) { BLUETOOTH("bluetooth"), LOCATION("location") }
