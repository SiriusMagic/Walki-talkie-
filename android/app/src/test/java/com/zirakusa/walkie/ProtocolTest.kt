package com.zirakusa.walkie

import com.zirakusa.walkie.net.AudioPacket
import com.zirakusa.walkie.net.CallMsg
import com.zirakusa.walkie.net.CallOp
import com.zirakusa.walkie.net.CallPolicy
import com.zirakusa.walkie.net.Hello
import com.zirakusa.walkie.net.Images
import com.zirakusa.walkie.net.Incoming
import com.zirakusa.walkie.net.MediaPacket
import com.zirakusa.walkie.net.NEARBY_MAX_BYTES
import com.zirakusa.walkie.net.Notes
import com.zirakusa.walkie.net.Opus
import com.zirakusa.walkie.net.Packet
import com.zirakusa.walkie.net.Wire
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ProtocolTest {
    @Test fun helloRoundTripsAndIsCleaned() {
        val h = Hello("TUZ3+/=", "YWJj", opus = true, calls = CallPolicy.FAVORITES, app = 2)
        assertEquals(Incoming.Hi(h), Packet.read(Packet.hello(h)))
        val evil = """{"v":1,"t":"hello","pub":"a b<script>","calls":"admin","app":5000}""".toByteArray()
        val got = (Packet.read(evil) as Incoming.Hi).hello
        assertEquals("abscript", got.pub); assertEquals(CallPolicy.NOBODY, got.calls); assertEquals(99, got.app)
        assertEquals(Incoming.Proof(byteArrayOf(1, 2, 3)), Packet.read(Packet.proof(byteArrayOf(1, 2, 3))))
    }

    @Test fun callMessagesRoundTripAndUnknownOpsAreRefused() {
        val m = CallMsg(CallOp.DECLINE, "id-1", "busy")
        assertEquals(Incoming.Call(m), Packet.read(Packet.call(m)))
        assertNull(Packet.read("""{"v":1,"t":"call","op":"record","call":"x"}""".toByteArray()))
        assertNull(Packet.read("""{"v":1,"t":"call","op":"invite","call":""}""".toByteArray()))
        assertNull(Packet.text(Packet.call(m))) // not a chat message
    }

    @Test fun pingPong() {
        assertEquals(Incoming.Ping(42), Packet.read(Packet.ping(42)))
        assertEquals(Incoming.Pong(42), Packet.read(Packet.pong(42)))
    }

    @Test fun audioPacketsRoundTripAndBrokenOnesAreRefused() {
        val p = AudioPacket(opus = true, seq = 65535, frames = listOf(byteArrayOf(1, 2, 3), ByteArray(40) { 9 }))
        assertEquals(Incoming.Audio(p), Packet.read(p.encode()))
        val bytes = p.encode()
        assertNull(AudioPacket.decode(bytes.copyOf(bytes.size - 1))) // truncated
        assertNull(AudioPacket.decode(bytes + 0)) // trailing garbage
        assertNull(AudioPacket.decode(byteArrayOf(AudioPacket.TAG, 7, 0, 0, 0))) // unknown codec
    }

    @Test fun mediaPacketsAreCheckedAndCapped() {
        val img = MediaPacket(note = false, mime = "image/jpeg", seconds = 0, data = ByteArray(1000) { 1 })
        assertEquals(Incoming.Media(img), Packet.read(img.encode()))
        val note = MediaPacket(note = true, mime = "audio/ogg", seconds = 12, data = ByteArray(5000))
        assertEquals(Incoming.Media(note), Packet.read(note.encode()))
        assertNull(Packet.read(img.copy(data = ByteArray(MediaPacket.MAX_IMAGE + 1)).encode()))
        assertNull(Packet.read(img.copy(mime = "text/html").encode()))
        assertNull(Packet.read(note.copy(seconds = 61).encode()))
        assertNull(Packet.read(note.copy(seconds = 0).encode()))
        assertNull(Packet.read(note.copy(mime = "audio/x-anything").encode()))
        assertNull(Packet.read(note.copy(data = ByteArray(0)).encode()))
        assertNull(Packet.read(byteArrayOf(MediaPacket.TAG, 'N'.code.toByte(), 0x7f, 0x7f)))
        assertNull(Packet.read(ByteArray(Packet.MAX_PACKET + 1) { MediaPacket.TAG })) // too big: dropped before parsing
    }

    @Test fun mediaAlwaysFitsOneNearbyPayload() {
        // ConnectionsClient.MAX_BYTES_DATA_SIZE read from play-services-nearby 19.5.1 with javap: 1047552.
        assertEquals(1_047_552, NEARBY_MAX_BYTES)
        assertTrue(Packet.MAX_PACKET < NEARBY_MAX_BYTES)
        assertTrue(MediaPacket(true, "audio/ogg", 60, ByteArray(MediaPacket.MAX_NOTE)).encode().size <= Packet.MAX_PACKET)
    }

    @Test fun oldTextPacketsStillWork() {
        assertEquals("hola", Packet.text("""{"v":1,"t":"msg","text":"hola"}""".toByteArray()))
    }

    @Test fun pushToTalkHeaderIsEvenAndOldStreamsArePcm() {
        assertEquals(0, Wire.HEADER_SIZE % 2) // a 0.1.0 phone plays it as 3 samples, not shifted noise
        assertEquals(Wire.OPUS, Wire.codec(Wire.header(Wire.OPUS)))
        assertEquals(Wire.PCM, Wire.codec(Wire.header(Wire.PCM)))
        assertNull(Wire.codec(ByteArray(6) { 3 })) // raw PCM from 0.1.0
        val out = ByteArrayOutputStream()
        Wire.writeFrame(out, byteArrayOf(5, 6, 7)); Wire.writeFrame(out, ByteArray(40) { 1 })
        val input = ByteArrayInputStream(out.toByteArray())
        assertArrayEquals(byteArrayOf(5, 6, 7), Wire.readFrame(input))
        assertEquals(40, Wire.readFrame(input)!!.size)
        assertNull(Wire.readFrame(input))
    }

    @Test fun opusHeaderFollowsRfc7845() {
        val h = Opus.head()
        assertEquals(19, h.size)
        assertEquals("OpusHead", String(h, 0, 8))
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, h[8].toInt()); assertEquals(1, h[9].toInt()) // version, mono
        assertEquals(16_000, b.getInt(12))
        assertEquals(640, Opus.FRAME_BYTES) // 20 ms at 16 kHz, 16-bit
    }

    @Test fun imageSizes() {
        assertEquals(1, Images.sampleSize(1000, 800, 1280))
        assertEquals(2, Images.sampleSize(4000, 3000, 1280))
        assertEquals(8, Images.sampleSize(12000, 9000, 1280))
        assertEquals(1280 to 960, Images.fitted(4000, 3000, 1280))
        assertEquals(720 to 1280, Images.fitted(1080, 1920, 1280))
        assertEquals(100 to 50, Images.fitted(100, 50, 1280))
        assertTrue(Images.TARGET <= MediaPacket.MAX_IMAGE)
    }

    @Test fun exifOrientationTurnsPortraitsUpright() {
        assertEquals(0 to false, Images.turn(1))
        assertEquals(90 to false, Images.turn(6)) // the usual portrait from a phone camera
        assertEquals(180 to false, Images.turn(3)); assertEquals(270 to false, Images.turn(8))
        assertEquals(0 to true, Images.turn(2)); assertEquals(90 to true, Images.turn(5)); assertEquals(270 to true, Images.turn(7))
        assertEquals(0 to false, Images.turn(99))
    }

    @Test fun noteLength() {
        assertEquals(1, Notes.seconds(1000)); assertEquals(2, Notes.seconds(1600)); assertEquals(60, Notes.seconds(75_000))
        assertTrue(Notes.MIN_MS >= 1000)
    }
}
