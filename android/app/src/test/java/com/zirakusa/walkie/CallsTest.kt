package com.zirakusa.walkie

import com.zirakusa.walkie.net.CallBook
import com.zirakusa.walkie.net.CallEnd
import com.zirakusa.walkie.net.CallMsg
import com.zirakusa.walkie.net.CallOp
import com.zirakusa.walkie.net.CallPhase
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.Contacts
import com.zirakusa.walkie.net.JitterGate
import com.zirakusa.walkie.net.Link
import com.zirakusa.walkie.net.LinkStats
import com.zirakusa.walkie.net.Reach
import com.zirakusa.walkie.net.SendWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsTest {
    private var n = 0
    private val a = CallBook { "call-${++n}" }
    private val b = CallBook { "other" }

    @Test fun inviteAcceptTalkHangUp() {
        val invite = a.dial("B", "Bea", 0)!!.send.single()
        assertEquals(CallOp.INVITE, invite.second.op)
        assertEquals(CallPhase.OUTGOING, a.state.phase)
        assertNull(a.dial("C", "Carlos", 0)) // one call at a time
        b.received("A", "Ana", invite.second, allowed = true, now = 10)
        assertEquals(CallPhase.INCOMING, b.state.phase)
        val accept = b.accept(20).send.single()
        assertEquals(CallOp.ACCEPT, accept.second.op)
        a.received("B", "Bea", accept.second, allowed = true, now = 20)
        assertEquals(CallPhase.ACTIVE, a.state.phase)
        assertEquals(5, a.seconds(5_020))
        val end = a.hangup(65_020)
        assertEquals(CallOp.HANGUP, end.send.single().second.op)
        val e = end.ended!!
        assertEquals(CallEnd.DONE, e.end); assertEquals(65, e.seconds); assertTrue(e.outgoing)
        val other = b.received("A", "Ana", end.send.single().second, true, 65_020).ended!!
        assertEquals(CallEnd.DONE, other.end); assertFalse(other.outgoing)
        assertEquals(CallPhase.IDLE, a.state.phase); assertEquals(CallPhase.IDLE, b.state.phase)
    }

    @Test fun declineBusyAndRefused() {
        val invite = a.dial("B", "Bea", 0)!!.send.single().second
        b.received("A", "Ana", invite, true, 0)
        val decline = b.hangup(1).send.single().second
        assertEquals(CallEnd.DECLINED, a.received("B", "Bea", decline, true, 1).ended!!.end)

        val busyBook = CallBook { "x" }
        busyBook.dial("Z", "Zoe", 0)
        val invite2 = a.dial("B", "Bea", 2)!!.send.single().second
        val busy = busyBook.received("A", "Ana", invite2, true, 2)
        assertEquals("busy", busy.send.single().second.why)
        assertEquals(CallEnd.BUSY, a.received("B", "Bea", busy.send.single().second, true, 3).ended!!.end)

        val invite3 = a.dial("B", "Bea", 4)!!.send.single().second
        val blocked = CallBook { "y" }.received("A", "Ana", invite3, allowed = false, now = 4)
        assertEquals(CallEnd.BLOCKED, blocked.ended!!.end)
        assertEquals(CallEnd.REFUSED, a.received("B", "Bea", blocked.send.single().second, true, 5).ended!!.end)
    }

    @Test fun noAnswerAfterAMinuteAndCancel() {
        val invite = a.dial("B", "Bea", 0)!!.send.single().second
        b.received("A", "Ana", invite, true, 0)
        assertTrue(a.tick(CallBook.RING_MS - 1).ended == null)
        val timeout = a.tick(CallBook.RING_MS)
        assertEquals(CallEnd.NO_ANSWER, timeout.ended!!.end)
        assertEquals(CallOp.CANCEL, timeout.send.single().second.op)
        assertEquals(CallEnd.MISSED, b.received("A", "Ana", timeout.send.single().second, true, CallBook.RING_MS).ended!!.end)

        a.dial("B", "Bea", 0)
        assertEquals(CallEnd.CANCELLED, a.hangup(1).ended!!.end)
    }

    @Test fun staleAndForeignMessagesAreIgnored() {
        a.dial("B", "Bea", 0)
        assertNull(a.received("C", "Carlos", CallMsg(CallOp.DECLINE, "call-1"), true, 1).ended) // wrong peer
        assertNull(a.received("B", "Bea", CallMsg(CallOp.HANGUP, "old"), true, 1).ended) // wrong id
        val stale = b.received("A", "Ana", CallMsg(CallOp.ACCEPT, "nope"), true, 1)
        assertEquals(CallOp.HANGUP, stale.send.single().second.op)
        assertEquals(CallEnd.LOST, a.let { it.received("B", "Bea", CallMsg(CallOp.ACCEPT, "call-1"), true, 2); it.lost("B", 3).ended!!.end })
    }

    @Test fun whoMayCall() {
        val c = Contacts().with("id:x", favorite = true)
        assertTrue(c.mayCall("id:x", CallPolicy.FAVORITES)); assertFalse(c.mayCall("id:y", CallPolicy.FAVORITES))
        assertTrue(c.mayCall("id:y", CallPolicy.EVERYONE)); assertFalse(c.mayCall("id:x", CallPolicy.NOBODY))
    }

    @Test fun aliasesAndFavouritesPersist() {
        val c = Contacts().with("id:1", alias = "Mamá").with("id:9", favorite = true).with("name:Pixel", alias = "P", favorite = true)
        assertEquals("Mamá", c.display("id:1", "Pixel 8")); assertEquals("Luis", c.display("id:2", "Luis"))
        assertFalse(c.favorite("name:Pixel")) // a name anyone can copy is never a favourite
        assertFalse(c.mayCall("name:Pixel", CallPolicy.FAVORITES))
        val back = Contacts.fromJson(c.toJson())
        assertEquals("Mamá", back.display("id:1", "x")); assertTrue(back.favorite("id:9")); assertEquals("P", back.display("name:Pixel", "x"))
        assertFalse(Contacts.fromJson("""{"name:X":{"a":"","f":true}}""").favorite("name:X"))
        assertEquals("x", back.with("id:1", alias = "").display("id:1", "x"))
        assertEquals("Ana", Contacts().with("k", alias = "<A>n;a").display("k", "?")) // cleaned like names
        assertEquals("id:abc", Contacts.key("abc", "Ana")); assertEquals("name:Ana", Contacts.key("", "Ana"))
        assertEquals(0, Contacts.fromJson("broken").toJson().length - 2)
    }

    @Test fun lateAudioIsDroppedAndTheClockResyncs() {
        val g = JitterGate()
        assertTrue(g.accept(10, 0))
        assertTrue(g.accept(11, 100))
        assertFalse(g.accept(11, 120)) // duplicate
        assertFalse(g.accept(9, 130)) // older
        assertTrue(g.accept(12, 650)) // 450 ms late: still in time
        assertFalse(g.accept(13, 1000)) // 600 ms late: dropped
        assertFalse(g.weak)
        repeat(JitterGate.RESYNC - 2) { assertFalse(g.accept(14 + it, 5000L + it)) }
        assertTrue(g.weak)
        assertTrue(g.accept(100, 6000)) // after RESYNC late ones in a row, start again
        assertTrue(g.accept(101, 6100))
    }

    @Test fun sequenceWraps() {
        val g = JitterGate()
        assertTrue(g.accept(65534, 0)); assertTrue(g.accept(65535, 100)); assertTrue(g.accept(0, 200)); assertTrue(g.accept(1, 300))
    }

    @Test fun sendWindowDropsWhenBackedUp() {
        val w = SendWindow()
        repeat(SendWindow.MAX) { assertTrue(w.canSend()); w.sent(it.toLong()) }
        assertFalse(w.canSend()); assertEquals(1, w.dropped)
        w.done(0); assertTrue(w.canSend())
    }

    @Test fun reachFromLinkQuality() {
        assertEquals(Reach.UNKNOWN, Link.reach(LinkStats()))
        assertEquals(Reach.NEAR, Link.reach(LinkStats(rttMs = 40)))
        assertEquals(Reach.MEDIUM, Link.reach(LinkStats(rttMs = 400)))
        assertEquals(Reach.MEDIUM, Link.reach(LinkStats(rttMs = 40, lost = 1)))
        assertEquals(Reach.FAR, Link.reach(LinkStats(rttMs = 40, lost = 3)))
        assertEquals(Reach.FAR, Link.reach(LinkStats(rttMs = 1500)))
        var s = LinkStats()
        s = Link.answered(s, 90); assertEquals(90, s.rttMs)
        s = Link.answered(s, 900); assertEquals(360, s.rttMs) // smoothed
        repeat(10) { s = Link.pinged(s, unanswered = true) }
        assertEquals(Link.WINDOW, s.lost)
        assertEquals("wifi", LinkStats(quality = Link.HIGH).transport); assertEquals("bluetooth", LinkStats(quality = Link.LOW).transport)
    }
}
