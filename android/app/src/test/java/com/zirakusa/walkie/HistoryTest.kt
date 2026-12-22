package com.zirakusa.walkie

import com.zirakusa.walkie.net.ChatLine
import com.zirakusa.walkie.net.Delivery
import com.zirakusa.walkie.net.History
import com.zirakusa.walkie.net.Kind
import com.zirakusa.walkie.net.Sealer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 100 * History.DAY
    private val sealer = Sealer.memory()
    private fun history() = History(tmp.root, sealer) { now }

    @Test fun savesEncryptedAndReadsBack() {
        val h = history()
        h.add(3, ChatLine(now, "Luis", "secreto de familia", false, fromId = "id:1"))
        val file = tmp.root.listFiles()!!.single { it.isFile }
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("secreto")) // never in plain
        val back = history().load(3).single()
        assertEquals("secreto de familia", back.text); assertEquals("id:1", back.fromId)
        assertTrue(History(tmp.root, Sealer.memory()) { now }.load(3).isEmpty()) // another key cannot read it
    }

    @Test fun attachmentsAreSealedAndGoWithTheirLine() {
        val h = history()
        val audio = ByteArray(3000) { (it % 7).toByte() }
        val id = h.attach(audio)
        assertArrayEquals(audio, h.attachment(id))
        assertNull(h.attachment("../ch3.bin")) // only ids
        h.add(1, ChatLine(now, "Ana", "", true, 12, Kind.NOTE, file = id, bytes = audio.size))
        h.forget(1)
        assertNull(h.attachment(id))
        assertTrue(h.load(1).isEmpty())
    }

    @Test fun expiryDeletesOldLinesAndFiles() {
        val h = history()
        val id = h.attach(byteArrayOf(1, 2, 3))
        h.add(2, ChatLine(now - 8 * History.DAY, "Ana", "", true, 0, Kind.IMAGE, file = id))
        h.add(2, ChatLine(now - 2 * History.DAY, "Ana", "reciente", true))
        assertEquals(2, h.load(2).size)
        h.expiryDays = 7
        assertEquals(listOf("reciente"), h.load(2).map { it.text })
        assertNull(h.attachment(id))
        now += 6 * History.DAY
        assertTrue(h.load(2).isEmpty())
        h.expiryDays = 99 // not a choice: back to the default
        assertEquals(History.DEFAULT_EXPIRY, h.expiryDays)
    }

    @Test fun conversationsAndDeleteAll() {
        val h = history()
        h.add(1, ChatLine(now - 10, "a", "x", true)); h.add(5, ChatLine(now, "b", "y", true)); h.add(5, ChatLine(now, "b", "z", true))
        val id = h.attach(byteArrayOf(9))
        assertEquals(listOf(5, 1), h.conversations().map { it.channel })
        assertEquals(2, h.conversations().first().messages)
        h.forgetAll()
        assertTrue(h.conversations().isEmpty()); assertNull(h.attachment(id))
    }

    @Test fun keepsTheLastLines() {
        val h = history()
        repeat(History.MAX_LINES + 5) { h.add(4, ChatLine(now, "a", "$it", true)) }
        val lines = h.load(4)
        assertEquals(History.MAX_LINES, lines.size); assertEquals("5", lines.first().text)
    }

    @Test fun deliveryStateIsSavedAndSendingBecomesFailedAfterARestart() {
        val h = history()
        h.add(2, ChatLine(now, "Ana", "hola", true, id = "a", state = Delivery.SENDING))
        h.add(2, ChatLine(now, "Ana", "adiós", true, id = "b", state = Delivery.SENDING))
        h.update(2, "a", Delivery.SENT)
        assertEquals(listOf(Delivery.SENT, Delivery.FAILED), history().load(2).map { it.state })
    }

    @Test fun attachmentsHaveATotalCapOldestFirst() {
        val h = history()
        val first = h.attach(ByteArray(8 * 1024 * 1024))
        java.io.File(tmp.root, "att/$first").setLastModified(1000)
        val second = h.attach(ByteArray(8 * 1024 * 1024))
        java.io.File(tmp.root, "att/$second").setLastModified(2000)
        val third = h.attach(ByteArray(8 * 1024 * 1024))
        assertNull(h.attachment(first)) // over the cap: the oldest went
        assertTrue(h.attachment(second) != null && h.attachment(third) != null)
    }

    @Test fun tamperedFilesAreNotRead() {
        val h = history()
        h.add(6, ChatLine(now, "a", "x", true))
        val f = tmp.root.listFiles()!!.single { it.isFile }
        val bytes = f.readBytes(); bytes[bytes.size - 1] = (bytes.last() + 1).toByte(); f.writeBytes(bytes)
        assertTrue(h.load(6).isEmpty())
        assertNull(sealer.open(ByteArray(5)))
    }
}
