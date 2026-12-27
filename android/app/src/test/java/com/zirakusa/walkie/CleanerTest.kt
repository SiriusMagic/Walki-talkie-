package com.zirakusa.walkie

import com.zirakusa.walkie.net.Cleaner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real engine through its bridge, fed like a call: bursts of 100 ms to the loudspeaker, 20 ms from the microphone. */
class CleanerTest {
    private fun bytes(s: ShortArray) = ByteBuffer.allocate(s.size * 2).order(ByteOrder.nativeOrder()).apply { asShortBuffer().put(s) }.array()
    private fun shorts(b: ByteArray) = ShortArray(b.size / 2).also { ByteBuffer.wrap(b).order(ByteOrder.nativeOrder()).asShortBuffer().get(it) }
    private fun db(s: List<Short>) = 10 * log10(s.sumOf { it.toDouble() * it } / s.size / 32768.0 / 32768.0 + 1e-12)

    /** Syllables of changing pitch. */
    private fun voice(seconds: Int): ShortArray {
        val r = java.util.Random(3); var phase = 0.0; val out = ArrayList<Short>()
        while (out.size < seconds * 16_000) {
            val n = 1600 + r.nextInt(3200); val pitch = 110 + r.nextInt(140); val loud = if (r.nextInt(4) == 0) 0.0 else 3000.0 + r.nextInt(4000)
            val h = DoubleArray(12) { r.nextDouble() - .5 }
            repeat(n) { i -> phase += pitch / 16_000.0
                out += ((h.indices.sumOf { h[it] * sin(2 * PI * phase * (it + 1)) } + r.nextGaussian() * .1) * loud * sin(PI * i / n)).toInt().coerceIn(-32000, 32000).toShort() }
        }
        return out.take(seconds * 16_000).toShortArray()
    }

    @Test fun takesTheEchoOutOfACall() {
        assertTrue(Cleaner.available)
        val far = voice(12); val echo = ShortArray(far.size) { if (it < 1600) 0 else (far[it - 1600] / 3).toShort() }
        val sent = ArrayList<Short>()
        Cleaner.open()!!.use { c ->
            c.restart()
            for (i in 0 until far.size / 320) {
                // Like Android's Opus decoder: 48 kHz, here in stereo.
                if (i % 5 == 0) assertTrue(c.playing(bytes(ShortArray(1600 * 6) { far[i * 320 + it / 6] }), 48_000, 2))
                val frame = bytes(echo.copyOfRange(i * 320, i * 320 + 320))
                assertTrue(c.heard(frame, frame.size)); sent += shorts(frame).toList()
            }
        }
        val before = db(echo.drop(16_000 * 7)); val after = db(sent.drop(16_000 * 7))
        assertTrue("$before -> $after", before - after > 25)
    }

    @Test fun whatDoesNotFitIsRefusedAndLeftAsItWas() {
        val c = Cleaner.open()!!
        val pcm = ByteArray(640) { it.toByte() }; val same = pcm.clone()
        assertFalse(c.heard(pcm, 9999)); assertFalse(c.heard(pcm, -1)); assertArrayEquals(same, pcm)
        assertFalse(c.playing(pcm, 0, 1)); assertFalse(c.playing(pcm, -8000, 1)); assertFalse(c.playing(pcm, 16_000, 3)); assertFalse(c.playing(ByteArray(400_000), 48_000, 2))
        assertTrue(c.playing(ByteArray(0), 16_000, 1)); assertTrue(c.heard(ByteArray(3), 3))
        c.close(); c.close(); c.restart()
        assertFalse(c.heard(pcm, 640)); assertFalse(c.playing(pcm, 16_000, 1)); assertArrayEquals(same, pcm)
    }

    /** Hanging up while both threads are using it. */
    @Test fun closingInTheMiddleOfTheCallIsSafe() = repeat(40) {
        val c = Cleaner.open()!!; val go = AtomicBoolean(true); val failed = ArrayList<Throwable>()
        val threads = listOf<() -> Unit>({ c.playing(ByteArray(3840), 48_000, 1) }, { c.heard(ByteArray(640), 640) }, { c.restart() })
            .map { f -> thread { try { while (go.get()) f() } catch (e: Throwable) { synchronized(failed) { failed += e } } } }
        Thread.sleep(10); c.close(); Thread.sleep(2); go.set(false); threads.forEach { it.join() }
        assertEquals(emptyList<Throwable>(), failed)
    }
}
