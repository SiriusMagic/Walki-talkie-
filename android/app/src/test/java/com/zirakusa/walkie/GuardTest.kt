package com.zirakusa.walkie

import com.zirakusa.walkie.net.Asks
import com.zirakusa.walkie.net.CallEnd
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.ChatLine
import com.zirakusa.walkie.net.Decision
import com.zirakusa.walkie.net.Flood
import com.zirakusa.walkie.net.Identity
import com.zirakusa.walkie.net.Kind
import com.zirakusa.walkie.net.OneTimeToken
import com.zirakusa.walkie.net.RateLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardTest {
    @Test fun onlyTheIssuedTokenAcceptsAndOnlyOnce() {
        val t = OneTimeToken()
        assertFalse(t.use(null)) // an intent from another app carries no token
        assertFalse(t.use("anything"))
        val token = t.issue()
        assertEquals(32, token.length)
        assertFalse(t.use(null)); assertFalse(t.use(token.reversed())); assertFalse(t.use(token + "0"))
        assertTrue(t.use(token))
        assertFalse(t.use(token)) // once
        val next = t.issue(); assertNotEquals(token, next)
        t.clear(); assertFalse(t.use(next)) // the call ended
        val a = t.issue(); val b = t.issue()
        assertFalse(t.use(a)); assertTrue(t.use(b)) // only the latest call's token
    }

    @Test fun invitationsAreRateLimitedPerPhone() {
        val r = RateLimit(3, 60_000)
        repeat(3) { assertTrue(r.allow("id:x", it * 1000L)) }
        assertFalse(r.allow("id:x", 5000))
        assertTrue(r.allow("id:y", 5000))
        assertTrue(r.allow("id:x", 60_001))
    }

    @Test fun callAndForgetAreOnlyEverAQuestion() {
        assertEquals(Decision.ASK, Asks.call(on = true, idle = true, pending = false, found = true, modern = true))
        assertEquals(Decision.OFF, Asks.call(false, true, false, true, true))
        assertEquals(Decision.BUSY, Asks.call(true, false, false, true, true))
        assertEquals(Decision.BUSY, Asks.call(true, true, true, true, true))
        assertEquals(Decision.CANNOT, Asks.call(true, true, false, true, modern = false))
        assertEquals(Decision.CANNOT, Asks.call(true, true, false, found = false, modern = false))
        assertEquals(Decision.ASK, Asks.forget(false, setOf(1, 3), 3))
        assertEquals(Decision.ASK, Asks.forget(false, setOf(1), null))
        assertEquals(Decision.EMPTY, Asks.forget(false, setOf(1), 4))
        assertEquals(Decision.EMPTY, Asks.forget(false, emptySet(), null))
        assertEquals(Decision.BUSY, Asks.forget(true, setOf(1), 1))
        // No input ever makes a call or a delete DIRECT.
        for (on in listOf(true, false)) for (idle in listOf(true, false)) for (p in listOf(true, false))
            for (f in listOf(true, false)) for (m in listOf(true, false)) assertNotEquals(Decision.DIRECT, Asks.call(on, idle, p, f, m))
        for (p in listOf(true, false)) for (ch in listOf(null, 1, 2)) assertNotEquals(Decision.DIRECT, Asks.forget(p, setOf(1), ch))
    }

    @Test fun openingWhoCanCallAsksTighteningDoesNot() {
        assertEquals(Decision.ASK, Asks.policy(CallPolicy.NOBODY, CallPolicy.FAVORITES, false))
        assertEquals(Decision.ASK, Asks.policy(CallPolicy.FAVORITES, CallPolicy.EVERYONE, false))
        assertEquals(Decision.ASK, Asks.policy(CallPolicy.NOBODY, CallPolicy.EVERYONE, false))
        assertEquals(Decision.BUSY, Asks.policy(CallPolicy.NOBODY, CallPolicy.EVERYONE, true))
        assertEquals(Decision.DIRECT, Asks.policy(CallPolicy.EVERYONE, CallPolicy.NOBODY, true))
        assertEquals(Decision.DIRECT, Asks.policy(CallPolicy.FAVORITES, CallPolicy.FAVORITES, false))
    }

    @Test fun addingAFavouriteThatCouldCallAsks() {
        assertEquals(Decision.ASK, Asks.favorite(add = true, policy = CallPolicy.FAVORITES, verified = true, pending = false))
        assertEquals(Decision.DIRECT, Asks.favorite(true, CallPolicy.EVERYONE, true, false))
        assertEquals(Decision.DIRECT, Asks.favorite(false, CallPolicy.FAVORITES, true, true))
        assertEquals(Decision.CANNOT, Asks.favorite(true, CallPolicy.FAVORITES, verified = false, pending = false))
        assertEquals(Decision.BUSY, Asks.favorite(true, CallPolicy.FAVORITES, true, true))
    }

    @Test fun repeatedMissedCallsAreCollapsed() {
        val missed = ChatLine(0, "Luis", CallEnd.MISSED.code, false, kind = Kind.CALL, fromId = "id:1")
        assertTrue(Flood.repeated(missed, missed.copy(at = 1000)))
        assertFalse(Flood.repeated(missed, missed.copy(at = Flood.COLLAPSE_MS)))
        assertFalse(Flood.repeated(missed, missed.copy(at = 1000, fromId = "id:2")))
        assertFalse(Flood.repeated(missed, missed.copy(at = 1000, text = CallEnd.DONE.code)))
        assertFalse(Flood.repeated(null, missed))
    }

    @Test fun identityProofCannotBeFaked() {
        val ana = Identity.memory(); val eve = Identity.memory()
        val challenge = Identity.challenge()
        val proof = ana.sign(challenge)
        val anaKey = Identity.publicKey(ana.publicBase64)!!
        assertTrue(Identity.verify(anaKey, challenge, proof))
        assertFalse(Identity.verify(anaKey, Identity.challenge(), proof)) // a replay on another connection
        assertFalse(Identity.verify(anaKey, challenge, eve.sign(challenge))) // Eve claims Ana's key without her private key
        assertFalse(Identity.verify(anaKey, challenge, ByteArray(300)))
        assertEquals(ana.fingerprint, Identity.fingerprint(anaKey.encoded))
        assertEquals(32, ana.fingerprint.length); assertNotEquals(ana.fingerprint, eve.fingerprint)
        assertNull(Identity.publicKey("not a key")); assertNull(Identity.publicKey("A".repeat(400)))
    }
}
