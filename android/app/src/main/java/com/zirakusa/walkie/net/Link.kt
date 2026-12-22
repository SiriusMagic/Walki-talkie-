package com.zirakusa.walkie.net

/** Rough distance, guessed from how well the link works (Nearby gives apps no signal strength). */
enum class Reach(val code: String) { NEAR("near"), MEDIUM("medium"), FAR("far"), UNKNOWN("unknown") }

/** How the link to one phone is going: Nearby's bandwidth class and the round trip of our pings. */
data class LinkStats(val quality: Int = 0, val rttMs: Int = -1, val sent: Int = 0, val lost: Int = 0) {
    /** Transport behind Nearby's bandwidth class: HIGH is Wi-Fi (Direct, hotspot or LAN), LOW and MEDIUM Bluetooth. */
    val transport: String get() = when (quality) { Link.HIGH -> "wifi"; Link.LOW, Link.MEDIUM -> "bluetooth"; else -> "unknown" }
}

/**
 * The approximate «cerca / media / lejos» without location: Android does not give apps the radio signal (RSSI) of a
 * Nearby Connections link, so this is the quality of the link (round trip of a small ping every few seconds and
 * pings lost), which falls as the phones move apart or walls get in the way. It is not a measure of metres. Pure.
 */
object Link {
    // Nearby's BandwidthInfo.Quality values (kept here so the JVM tests need no Play Services).
    const val UNKNOWN = 0; const val LOW = 1; const val MEDIUM = 2; const val HIGH = 3
    /** How many recent pings [LinkStats.sent]/[LinkStats.lost] look at. */
    const val WINDOW = 6

    fun reach(s: LinkStats): Reach = when {
        s.rttMs < 0 && s.lost == 0 -> Reach.UNKNOWN
        s.lost >= 3 || s.rttMs > 900 -> Reach.FAR
        s.lost >= 1 || s.rttMs > 250 -> Reach.MEDIUM
        else -> Reach.NEAR
    }

    /** A new round trip: smooth it (so one slow ping does not jump the label) and count it as answered. */
    fun answered(s: LinkStats, rttMs: Int): LinkStats {
        val rtt = if (s.rttMs < 0) rttMs else (s.rttMs * 2 + rttMs) / 3
        return s.copy(rttMs = rtt, lost = (s.lost - 1).coerceAtLeast(0))
    }

    /** A ping went out; one still unanswered from the last round counts as lost (at most [WINDOW]). */
    fun pinged(s: LinkStats, unanswered: Boolean): LinkStats =
        s.copy(sent = s.sent + 1, lost = if (unanswered) (s.lost + 1).coerceAtMost(WINDOW) else s.lost)
}

/**
 * Receiving call audio: each packet carries ~[FRAME_MS] ms and a sequence number. One that arrives more than [LATE_MS]
 * after its time (first arrival + seq × [FRAME_MS]) is dropped instead of delaying everything after it; after
 * [RESYNC] late ones in a row the clock starts again (the link got slower for good). Duplicates and old ones are
 * dropped too. [weak] says «señal débil» when several of the recent packets were late. Pure.
 */
class JitterGate {
    private var baseAt = -1L
    private var baseSeq = 0
    private var last = -1
    private var lateRow = 0
    private val recent = ArrayDeque<Boolean>()

    /** True: play it. */
    fun accept(seq: Int, now: Long): Boolean {
        if (baseAt < 0) { reset(seq, now); return mark(true) }
        val ahead = (seq - last) and 0xFFFF
        if (ahead == 0 || ahead > 0x8000) return false // duplicate or older than the last one played
        val step = (seq - baseSeq) and 0xFFFF
        val late = now - (baseAt + step.toLong() * FRAME_MS) > LATE_MS
        if (late) {
            if (++lateRow >= RESYNC) { reset(seq, now); return mark(true) }
            return mark(false)
        }
        lateRow = 0; last = seq
        return mark(true)
    }

    val weak: Boolean get() = recent.count { !it } >= 3

    private fun reset(seq: Int, now: Long) { baseAt = now; baseSeq = seq; last = seq; lateRow = 0 }
    private fun mark(ok: Boolean): Boolean {
        recent.addLast(ok); if (recent.size > 20) recent.removeFirst()
        return ok
    }

    companion object {
        const val FRAME_MS = 100L
        const val LATE_MS = 500L
        const val RESYNC = 10
    }
}

/** Sending call audio: at most [MAX] packets on the way; more are dropped (no growing delay). Pure, thread-safe. */
class SendWindow {
    private val flying = HashSet<Long>()
    var dropped = 0; private set

    @Synchronized fun canSend(): Boolean = (flying.size < MAX).also { if (!it) dropped++ }
    @Synchronized fun sent(id: Long) { flying += id }
    @Synchronized fun done(id: Long) { flying -= id }
    @Synchronized fun clear() { flying.clear(); dropped = 0 }

    companion object { const val MAX = 4 }
}
