package com.zirakusa.walkie.net

import java.security.SecureRandom

/**
 * A random secret for one incoming call, put only inside the app's own immutable PendingIntent («Aceptar» in the
 * ringing notification). The activity is exported (it is the launcher), so an intent from another app reaches it too:
 * it accepts only when the intent carries this exact token, once. Pure: tested on the JVM.
 */
class OneTimeToken(private val random: SecureRandom = SecureRandom()) {
    private var current: String? = null

    @Synchronized fun issue(): String =
        ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }.also { current = it }

    /** True only for the token issued last, and only the first time; anything else (or nothing) is refused. */
    @Synchronized fun use(token: String?): Boolean {
        val ok = token != null && current != null && constantEquals(token, current!!)
        if (ok) current = null
        return ok
    }

    @Synchronized fun clear() { current = null }

    private fun constantEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var d = 0
        for (i in a.indices) d = d or (a[i].code xor b[i].code)
        return d == 0
    }
}

/** At most [max] events per key in [windowMs] (call invitations per phone). Pure, thread-safe. */
class RateLimit(private val max: Int, private val windowMs: Long) {
    private val seen = HashMap<String, ArrayDeque<Long>>()

    @Synchronized fun allow(key: String, now: Long): Boolean {
        val q = seen.getOrPut(key) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() >= windowMs) q.removeFirst()
        if (q.size >= max) return false
        q.addLast(now)
        if (seen.size > 64) seen.keys.firstOrNull { it != key }?.let(seen::remove)
        return true
    }
}

/**
 * Who decides what. Arka (or anything outside the person's own taps) never dials, deletes, adds a favourite or opens
 * «quién puede llamarme» by itself: these only put a question on the phone ([Decision.ASK]). Tightening is done at
 * once. Pure, so the rules are tested without Nearby.
 */
enum class Decision { DIRECT, ASK, BUSY, OFF, CANNOT, EMPTY }

object Asks {
    /** A call to a connected phone that runs 1.0.0+ ([modern]). Always a question, never a dial. */
    fun call(on: Boolean, idle: Boolean, pending: Boolean, found: Boolean, modern: Boolean): Decision = when {
        !on -> Decision.OFF
        !idle || pending -> Decision.BUSY
        !found || !modern -> Decision.CANNOT
        else -> Decision.ASK
    }

    /** Deleting one channel ([channel]) or all (null). Always a question, never a delete. */
    fun forget(pending: Boolean, saved: Set<Int>, channel: Int?): Decision = when {
        pending -> Decision.BUSY
        saved.isEmpty() || (channel != null && channel !in saved) -> Decision.EMPTY
        else -> Decision.ASK
    }

    /** «Quién puede llamarme»: tightening (towards nobody) is direct; opening it up asks the person. */
    fun policy(current: CallPolicy, wanted: CallPolicy, pending: Boolean): Decision = when {
        rank(wanted) <= rank(current) -> Decision.DIRECT
        pending -> Decision.BUSY
        else -> Decision.ASK
    }

    /**
     * A favourite change. Removing one, or adding one while favourites do not decide who may call, is direct; adding a
     * favourite while only favourites may call lets that phone call, so it asks. Only phones whose key was proved
     * ([verified]) can be favourites.
     */
    fun favorite(add: Boolean, policy: CallPolicy, verified: Boolean, pending: Boolean): Decision = when {
        !add -> Decision.DIRECT
        !verified -> Decision.CANNOT
        policy != CallPolicy.FAVORITES -> Decision.DIRECT
        pending -> Decision.BUSY
        else -> Decision.ASK
    }

    private fun rank(p: CallPolicy) = when (p) { CallPolicy.NOBODY -> 0; CallPolicy.FAVORITES -> 1; CallPolicy.EVERYONE -> 2 }
}

/** Chat lines that would flood the history. Pure. */
object Flood {
    const val COLLAPSE_MS = 10 * 60_000L

    /** A missed or blocked call from the same phone, with the same outcome, within [COLLAPSE_MS] is not logged again. */
    fun repeated(last: ChatLine?, next: ChatLine): Boolean = last != null && next.kind == Kind.CALL && last.kind == Kind.CALL &&
        next.text in setOf(CallEnd.MISSED.code, CallEnd.BLOCKED.code) && last.text == next.text &&
        last.fromId == next.fromId && next.at - last.at < COLLAPSE_MS
}

/** Nearby's limit for one BYTES payload (ConnectionsClient.MAX_BYTES_DATA_SIZE in play-services-nearby 19.5.1). */
const val NEARBY_MAX_BYTES = 1_047_552
