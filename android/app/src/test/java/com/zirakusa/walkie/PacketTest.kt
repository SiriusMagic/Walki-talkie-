package com.zirakusa.walkie

import com.zirakusa.walkie.net.Channels
import com.zirakusa.walkie.net.Needs
import com.zirakusa.walkie.net.Packet
import com.zirakusa.walkie.net.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketTest {
    @Test fun messageRoundTrips() = assertEquals("Hola, ¿me oyes?", Packet.text(Packet.message("  Hola, ¿me oyes?  ")))

    @Test fun refusesWhatIsNotAMessage() {
        assertNull(Packet.text(null))
        assertNull(Packet.text("no json".toByteArray()))
        assertNull(Packet.text("""{"v":2,"t":"msg","text":"x"}""".toByteArray()))
        assertNull(Packet.text("""{"v":1,"t":"msg","text":"   "}""".toByteArray()))
        assertNull(Packet.text(ByteArray(Packet.MAX_BYTES + 1) { 'a'.code.toByte() }))
    }

    @Test fun cleansControlCharactersAndLength() {
        assertEquals("ab\ncd", Packet.clean("a\u0000b\ncd\u0007"))
        assertEquals(Packet.MAX_TEXT, Packet.clean("x".repeat(5000)).length)
    }

    @Test fun namesAreSafe() {
        assertEquals("Ana_1", Packet.name("Ana_1<script>".replace("<script>", ""), "?"))
        assertEquals("Ana", Packet.name("A\"n;a", "?"))
        assertEquals("?", Packet.name("<>", "?"))
        assertEquals(24, Packet.name("x".repeat(40), "?").length)
    }

    @Test fun channelsAreSeparateServices() {
        assertEquals("com.zirakusa.walkie.ch3", Channels.serviceId(3))
        assertFalse(Channels.valid(0)); assertFalse(Channels.valid(17)); assertTrue(Channels.valid(16))
    }

    @Test fun permissionsPerAndroidVersion() {
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), Needs.radio(29))
        assertTrue("android.permission.ACCESS_FINE_LOCATION" in Needs.radio(31))
        assertTrue("android.permission.NEARBY_WIFI_DEVICES" in Needs.radio(34))
        assertFalse("android.permission.ACCESS_FINE_LOCATION" in Needs.radio(34))
        assertTrue(Needs.MIC in Needs.all(26)); assertTrue(Needs.NOTIFY in Needs.all(33)); assertFalse(Needs.NOTIFY in Needs.all(32))
    }

    @Test fun voiceSeconds() { assertEquals(0, Voice.seconds(0)); assertEquals(3, Voice.seconds(3L * 32_000)) }
}
