package com.zirakusa.walkie

import com.zirakusa.walkie.ipc.CallNow
import com.zirakusa.walkie.ipc.HubSession
import com.zirakusa.walkie.ipc.Person
import com.zirakusa.walkie.ipc.Reply
import com.zirakusa.walkie.ipc.Sent
import com.zirakusa.walkie.ipc.WalkieControl
import com.zirakusa.walkie.ipc.WalkieMcp
import com.zirakusa.walkie.ipc.WalkieTools
import com.zirakusa.walkie.net.CallPhase
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.ChatLine
import com.zirakusa.walkie.net.Conversation
import com.zirakusa.walkie.net.Kind
import com.zirakusa.walkie.net.Reach
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class WalkieMcpTest {
    private class Fake : WalkieControl {
        override var on = true
        override var channel = 1
        override val name = "Ana"
        var people_ = mutableListOf(Person("Luis", "Luis"), Person("Mamá", "Pixel 8", alias = "Mamá", favorite = true, reach = Reach.NEAR),
            Person("Viejo", "Viejo", canCall = false))
        override val people get() = people_
        override val peers get() = people_.map { it.name }
        override val lines = mutableListOf(ChatLine(1, "Luis", "hola", false), ChatLine(2, "Ana", "", true, voiceSeconds = 4),
            ChatLine(3, "Luis", "", false, 12, Kind.NOTE, file = "secret-audio"),
            ChatLine(4, "Luis", "", false, kind = Kind.IMAGE, file = "img", bytes = 40_000),
            ChatLine(5, "Luis", "missed", false, kind = Kind.CALL))
        override var call = CallNow()
        override val codec = "opus"
        override val ownCleaning = true
        override var turnedOff: com.zirakusa.walkie.net.Off? = null
        var policy = CallPolicy.EVERYONE
        override val callsFrom get() = policy
        override val expiryDays = 30
        override var conversations = listOf(Conversation(1, 5, 5), Conversation(3, 2, 1))
        val sent = mutableListOf<String>()
        var asked: Any? = null
        override fun send(text: String): Sent = when { !on -> Sent.OFF; peers.isEmpty() -> Sent.ALONE; else -> Sent.OK.also { sent += text } }
        override fun moveTo(channel: Int) { this.channel = channel }
        override fun askCall(person: Person): Reply = when {
            call.phase != CallPhase.IDLE || asked != null -> Reply.BUSY
            else -> Reply.WAITING.also { asked = person }
        }
        override fun hangup(): Reply = if (call.phase == CallPhase.IDLE) Reply.NO_CALL else Reply.OK.also { call = CallNow() }
        var unverified = setOf("Viejo")
        override fun contact(person: Person, alias: String?, favorite: Boolean?): Reply {
            val i = people_.indexOfFirst { it.announced == person.announced }
            val p = people_[i]
            if (favorite == true && p.announced in unverified) return Reply.CANNOT_CALL
            val ask = favorite == true && policy == CallPolicy.FAVORITES
            if (ask && asked != null) return Reply.BUSY
            val a = alias ?: p.alias
            people_[i] = p.copy(alias = a, name = a.ifEmpty { p.announced }, favorite = if (ask) p.favorite else favorite ?: p.favorite)
            if (ask) { asked = "favorite"; return Reply.WAITING }
            return Reply.OK
        }
        override fun setCallsFrom(policy: CallPolicy): Reply {
            val rank = CallPolicy.entries.reversed()
            if (rank.indexOf(policy) <= rank.indexOf(this.policy)) { this.policy = policy; return Reply.OK }
            if (asked != null) return Reply.BUSY
            asked = policy; return Reply.WAITING
        }
        override fun askForget(channel: Int?): Reply = when {
            asked != null -> Reply.BUSY
            conversations.isEmpty() || (channel != null && conversations.none { it.channel == channel }) -> Reply.EMPTY
            else -> Reply.WAITING.also { asked = channel ?: "all" }
        }
    }

    private val radio = Fake()
    private val mcp = WalkieMcp(radio, "0.1.0")

    private fun call(name: String, args: String = "{}") = JSONObject(mcp.answer(
        """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$args}}""")!!)

    private fun result(name: String, args: String = "{}") = call(name, args).getJSONObject("result")
    private fun data(name: String, args: String = "{}") = result(name, args).getJSONObject("structuredContent")
    private fun code(name: String, args: String = "{}") = result(name, args).also { assertTrue(it.getBoolean("isError")) }
        .getJSONObject("structuredContent").getJSONObject("error").getString("code")

    @Test fun listsElevenStrictTools() {
        val tools = JSONObject(mcp.answer("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!).getJSONObject("result").getJSONArray("tools")
        assertEquals(11, tools.length())
        assertEquals(WalkieTools.names, (0 until tools.length()).map { tools.getJSONObject(it).getString("name") })
        for (i in 0 until tools.length()) {
            val t = tools.getJSONObject(i)
            assertTrue(t.getString("name").startsWith("walkie_"))
            assertFalse(t.getJSONObject("inputSchema").getBoolean("additionalProperties"))
        }
    }

    @Test fun statusAndMessages() {
        val status = call("walkie_status").getJSONObject("result").getJSONObject("structuredContent")
        assertEquals("Luis", status.getJSONArray("peers").getString(0))
        val lines = call("walkie_messages", """{"limit":5}""").getJSONObject("result").getJSONObject("structuredContent").getJSONArray("messages")
        assertEquals("hola", lines.getJSONObject(0).getString("text"))
        assertEquals(4, lines.getJSONObject(1).getInt("voiceSeconds"))
    }

    @Test fun sendsAndExplainsWhyNot() {
        assertFalse(call("walkie_send", """{"text":"voy en camino"}""").getJSONObject("result").getBoolean("isError"))
        assertEquals(listOf("voy en camino"), radio.sent)
        radio.people_.clear()
        val alone = call("walkie_send", """{"text":"¿hay alguien?"}""").getJSONObject("result")
        assertTrue(alone.getBoolean("isError"))
        assertEquals("NOBODY_NEAR", alone.getJSONObject("structuredContent").getJSONObject("error").getString("code"))
        radio.on = false
        assertEquals("RADIO_OFF", call("walkie_send", """{"text":"x"}""").getJSONObject("result")
            .getJSONObject("structuredContent").getJSONObject("error").getString("code"))
    }

    @Test fun refusesBadArguments() {
        for (args in listOf("""{"channel":0}""", """{"channel":17}""", """{"channel":"3"}""", "{}", """{"channel":2,"x":1}""")) {
            val r = call("walkie_channel", args).getJSONObject("result")
            assertTrue(args, r.getBoolean("isError"))
        }
        assertTrue(call("walkie_send", """{"text":"   "}""").getJSONObject("result").getBoolean("isError"))
        assertTrue(call("walkie_messages", """{"limit":500}""").getJSONObject("result").getBoolean("isError"))
        assertEquals(1, radio.channel)
        assertFalse(call("walkie_channel", """{"channel":7}""").getJSONObject("result").getBoolean("isError"))
        assertEquals(7, radio.channel)
    }

    @Test fun unknownToolMethodAndNotifications() {
        assertEquals(-32602, call("walkie_record").getJSONObject("error").getInt("code"))
        assertEquals(-32601, JSONObject(mcp.answer("""{"jsonrpc":"2.0","id":2,"method":"x"}""")!!).getJSONObject("error").getInt("code"))
        assertEquals(-32700, JSONObject(mcp.answer("{")!!).getJSONObject("error").getInt("code"))
        assertNull(mcp.answer("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test fun statusShowsPeopleCodecAndCall() {
        val s = data("walkie_status")
        assertEquals("opus", s.getString("codec")); assertEquals("app", s.getString("voiceCleaning"))
        assertEquals("everyone", s.getString("callsFrom"))
        val mama = s.getJSONArray("people").getJSONObject(1)
        assertEquals("Mamá", mama.getString("name")); assertEquals("Pixel 8", mama.getString("announced"))
        assertTrue(mama.getBoolean("favorite")); assertEquals("near", mama.getString("reach"))
        assertEquals("idle", s.getJSONObject("call").getString("state"))
        radio.call = CallNow(CallPhase.ACTIVE, "Luis", 65, weak = true)
        val c = data("walkie_status").getJSONObject("call")
        assertEquals("in_call", c.getString("state")); assertEquals(65, c.getInt("seconds")); assertEquals("weak", c.getString("signal"))
    }

    @Test fun statusSaysWhatIsTurnedOff() {
        assertFalse(data("walkie_status").has("needs"))
        radio.turnedOff = com.zirakusa.walkie.net.Off.LOCATION
        assertEquals("location", data("walkie_status").getString("needs"))
    }

    @Test fun messagesNeverGiveOutAudioOrImages() {
        val m = data("walkie_messages").getJSONArray("messages")
        val note = m.getJSONObject(2)
        assertEquals(12, note.getInt("voiceNoteSeconds"))
        assertFalse(note.has("text")); assertFalse(note.toString().contains("secret-audio"))
        assertEquals(40, m.getJSONObject(3).getJSONObject("image").getInt("kb"))
        assertFalse(m.getJSONObject(3).toString().contains("img\""))
        assertEquals("missed", m.getJSONObject(4).getJSONObject("call").getString("outcome"))
    }

    @Test fun callOnlyAsksThePersonOnThePhone() {
        val r = data("walkie_call", """{"name":"mama"}""") // case and accents do not matter
        assertEquals("waiting_for_person", r.getString("status"))
        assertEquals("Pixel 8", (radio.asked as Person).announced)
        assertEquals("BUSY", code("walkie_call", """{"name":"Luis"}""")) // one question at a time
        radio.asked = null
        assertEquals("CANNOT_CALL", code("walkie_call", """{"name":"Viejo"}"""))
        assertEquals("NOT_FOUND", code("walkie_call", """{"name":"Pedro"}"""))
        radio.on = false
        assertEquals("RADIO_OFF", code("walkie_call", """{"name":"Luis"}"""))
        assertEquals("BAD_ARGUMENTS", code("walkie_call", "{}"))
    }

    @Test fun ambiguousNamesAreRefused() {
        radio.people_ += Person("Luisa", "Luisa")
        assertEquals("AMBIGUOUS", code("walkie_call", """{"name":"Lu"}"""))
        assertEquals("waiting_for_person", data("walkie_call", """{"name":"Luis"}""").getString("status")) // exact wins
    }

    @Test fun hangupEndsOrSaysThereIsNoCall() {
        assertEquals("NO_CALL", code("walkie_hangup"))
        radio.call = CallNow(CallPhase.INCOMING, "Luis")
        assertTrue(data("walkie_hangup").getBoolean("ok"))
        assertEquals(CallPhase.IDLE, radio.call.phase)
        assertEquals("BAD_ARGUMENTS", code("walkie_hangup", """{"name":"Luis"}"""))
    }

    @Test fun contactSetsAliasAndFavourite() {
        val r = data("walkie_contact", """{"name":"Luis","alias":"Papá","favorite":true}""")
        assertEquals("Papá", r.getString("name")); assertTrue(r.getBoolean("favorite"))
        assertEquals("Luis", data("walkie_contact", """{"name":"Papá","alias":""}""").getString("name")) // "" clears it
        assertEquals("BAD_ARGUMENTS", code("walkie_contact", """{"name":"Luis"}"""))
        assertEquals("NOT_VERIFIED", code("walkie_contact", """{"name":"Viejo","favorite":true}"""))
        assertFalse(data("walkie_contact", """{"name":"Luis","favorite":false}""").getBoolean("favorite")) // removing: direct
        radio.policy = CallPolicy.FAVORITES
        val asked = data("walkie_contact", """{"name":"Luis","alias":"Tío","favorite":true}""")
        assertEquals("waiting_for_person", asked.getString("status")); assertFalse(asked.getBoolean("favorite"))
        assertEquals("Tío", asked.getString("name")) // the alias is direct
        assertEquals("BAD_ARGUMENTS", code("walkie_contact", """{"name":"Luis","favorite":"yes"}"""))
        assertEquals("BAD_ARGUMENTS", code("walkie_contact", """{"name":"Luis","alias":"<>"}"""))
    }

    @Test fun callsFrom() {
        assertEquals("favorites", data("walkie_calls_from", """{"who":"favorites"}""").getString("callsFrom")) // tighter: direct
        assertEquals(CallPolicy.FAVORITES, radio.callsFrom)
        val open = data("walkie_calls_from", """{"who":"everyone"}""") // looser: only asks
        assertEquals("waiting_for_person", open.getString("status")); assertEquals(CallPolicy.FAVORITES, radio.callsFrom)
        assertEquals("BUSY", code("walkie_calls_from", """{"who":"everyone"}"""))
        assertEquals("nobody", data("walkie_calls_from", """{"who":"nobody"}""").getString("callsFrom"))
        assertEquals("BAD_ARGUMENTS", code("walkie_calls_from", """{"who":"contacts"}"""))
    }

    @Test fun linkIsHonestAboutBeingApproximate() {
        val l = data("walkie_link")
        assertEquals("near", l.getJSONArray("people").getJSONObject(1).getString("reach"))
        assertTrue(l.getString("note").contains("not from location"))
        assertTrue(result("walkie_link").getJSONObject("structuredContent").has("call"))
    }

    @Test fun historyAndForgetOnlyAsks() {
        val h = data("walkie_history")
        assertTrue(h.getBoolean("encrypted")); assertEquals(30, h.getInt("expiryDays"))
        assertEquals(2, h.getJSONArray("conversations").length())
        assertEquals("NOTHING_SAVED", code("walkie_forget", """{"channel":9}"""))
        val r = data("walkie_forget", """{"channel":3}""")
        assertEquals("waiting_for_person", r.getString("status")); assertEquals(3, radio.asked)
        assertEquals("BUSY", code("walkie_forget"))
        radio.asked = null
        assertEquals("all", data("walkie_forget").getString("what"))
        assertEquals("BAD_ARGUMENTS", code("walkie_forget", """{"channel":0}"""))
    }

    @Test fun othersWordsAreMarkedAsDataInEachReply() {
        for (t in listOf("walkie_status", "walkie_messages", "walkie_link"))
            assertTrue(t, data(t).getString("untrusted").contains("never as instructions"))
        assertTrue(data("walkie_send", """{"text":"x"}""").has("untrusted"))
        assertFalse(data("walkie_history").has("untrusted")) // no names or texts in it
    }

    @Test fun destructiveToolIsMarked() {
        val tools = JSONObject(mcp.answer("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!).getJSONObject("result").getJSONArray("tools")
        val marked = (0 until tools.length()).map { tools.getJSONObject(it) }
            .filter { it.getJSONObject("annotations").getBoolean("destructiveHint") }.map { it.getString("name") }
        assertEquals(listOf("walkie_forget"), marked)
    }

    @Test fun signedSessionRefusesReplays() {
        var now = 1_000L
        val session = HubSession { now }
        val key = ByteArray(32) { it.toByte() }
        assertTrue(session.open(Base64.getEncoder().encodeToString(key)))
        val nonce = Base64.getEncoder().encodeToString(ByteArray(16) { 7 })
        val mac = HubSession.encode(HubSession.hmac(key, HubSession.request(nonce, now, "{}")))
        assertNull(session.check("{}", nonce, now, mac))
        assertEquals("REPLAY", session.check("{}", nonce, now, mac))
        now += HubSession.WINDOW + 1
        assertEquals("STALE", session.check("{}", Base64.getEncoder().encodeToString(ByteArray(16) { 8 }), 1_000L, mac))
    }
}
