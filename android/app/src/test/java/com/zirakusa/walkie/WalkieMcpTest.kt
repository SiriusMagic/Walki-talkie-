package com.zirakusa.walkie

import com.zirakusa.walkie.ipc.HubSession
import com.zirakusa.walkie.ipc.Sent
import com.zirakusa.walkie.ipc.WalkieControl
import com.zirakusa.walkie.ipc.WalkieMcp
import com.zirakusa.walkie.net.ChatLine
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
        override var peers = listOf("Luis")
        override val lines = mutableListOf(ChatLine(1, "Luis", "hola", false), ChatLine(2, "Ana", "", true, voiceSeconds = 4))
        val sent = mutableListOf<String>()
        override fun send(text: String): Sent = when { !on -> Sent.OFF; peers.isEmpty() -> Sent.ALONE; else -> Sent.OK.also { sent += text } }
        override fun moveTo(channel: Int) { this.channel = channel }
    }

    private val radio = Fake()
    private val mcp = WalkieMcp(radio, "0.1.0")

    private fun call(name: String, args: String = "{}") = JSONObject(mcp.answer(
        """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$args}}""")!!)

    @Test fun listsFourStrictTools() {
        val tools = JSONObject(mcp.answer("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!).getJSONObject("result").getJSONArray("tools")
        assertEquals(4, tools.length())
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
        radio.peers = emptyList()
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
        assertEquals(-32602, call("walkie_delete").getJSONObject("error").getInt("code"))
        assertEquals(-32601, JSONObject(mcp.answer("""{"jsonrpc":"2.0","id":2,"method":"x"}""")!!).getJSONObject("error").getInt("code"))
        assertEquals(-32700, JSONObject(mcp.answer("{")!!).getJSONObject("error").getInt("code"))
        assertNull(mcp.answer("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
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
