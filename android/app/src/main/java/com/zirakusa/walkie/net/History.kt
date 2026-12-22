package com.zirakusa.walkie.net

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM: a fresh 12-byte IV in front of every sealed blob. [key]: the Keystore's on the phone, any in tests. */
class Sealer(private val key: () -> SecretKey) {
    fun seal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return c.iv + c.doFinal(plain)
    }

    fun open(sealed: ByteArray): ByteArray? = runCatching {
        if (sealed.size < IV + 16) return null
        Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV)) }
            .doFinal(sealed, IV, sealed.size - IV)
    }.getOrNull()

    companion object {
        private const val MODE = "AES/GCM/NoPadding"
        private const val IV = 12
        private const val ALIAS = "walkie-history"

        /** The key lives in the Android Keystore (hardware-backed where the phone has it) and never leaves it. */
        fun keystore(): Sealer = Sealer {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }

        /** For the JVM tests: a random key in memory. */
        fun memory(): Sealer {
            val k = KeyGenerator.getInstance("AES").apply { init(256, SecureRandom()) }.generateKey()
            return Sealer { k }
        }
    }
}

/** One saved conversation (a channel): how many lines and when the last one came. */
data class Conversation(val channel: Int, val messages: Int, val lastAt: Long)

/**
 * The chat history, kept only on this phone (owner's decision): one encrypted file per channel and one per image or
 * voice note, in the app's private storage, sealed with a key from the Android Keystore. Never backed up (see
 * data_extraction_rules.xml), never sent anywhere but to the phones in the chat. Lines older than [expiryDays] are
 * deleted with their files; «Borrar todo» and per-channel delete remove everything. Thread-safe. Tested on the JVM.
 */
class History(private val dir: File, private val sealer: Sealer, private val now: () -> Long = System::currentTimeMillis) {
    private val files = File(dir, "att")
    var expiryDays: Int = DEFAULT_EXPIRY
        set(value) { field = value.takeIf { it in EXPIRY_CHOICES } ?: DEFAULT_EXPIRY; prune() }

    init { dir.mkdirs(); files.mkdirs() }

    /** The channel's lines, oldest first, without the expired ones. */
    @Synchronized fun load(channel: Int): List<ChatLine> = read(channel).filter { fresh(it) }
        .map { if (it.state == Delivery.SENDING) it.copy(state = Delivery.FAILED) else it } // the app closed while sending

    @Synchronized fun add(channel: Int, line: ChatLine) {
        val lines = (read(channel) + line).filter { fresh(it) }
        val kept = lines.takeLast(MAX_LINES)
        (lines - kept.toSet()).forEach { drop(it) }
        write(channel, kept)
    }

    /**
     * Seals a voice note into a new attachment file; its id goes in [ChatLine.file]. Photos are never written here
     * (owner's decision: only messages and voice notes are saved). When all attachments pass [MAX_FILES_BYTES], the
     * oldest are deleted first (their lines stay, marked as no longer available).
     */
    @Synchronized fun attach(data: ByteArray): String {
        val id = java.util.UUID.randomUUID().toString()
        File(files, id).writeBytes(sealer.seal(data))
        trimFiles()
        return id
    }

    /** Sets the delivery state of the line [id] (sending → sent or failed). */
    @Synchronized fun update(channel: Int, id: String, state: Delivery) {
        if (id.isEmpty()) return
        val lines = read(channel)
        if (lines.none { it.id == id }) return
        write(channel, lines.map { if (it.id == id) it.copy(state = state) else it })
    }

    private fun trimFiles() {
        val all = files.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = all.sumOf { it.length() }
        for (f in all) { if (total <= MAX_FILES_BYTES) break; total -= f.length(); f.delete() }
    }

    /** The plain bytes of an attachment (to show an image or play a note on this phone); null if gone. */
    @Synchronized fun attachment(id: String): ByteArray? {
        if (!ID.matches(id)) return null
        val f = File(files, id)
        return if (f.isFile) sealer.open(f.readBytes()) else null
    }

    /** Every saved channel, newest first. */
    @Synchronized fun conversations(): List<Conversation> = (Channels.FIRST..Channels.LAST).mapNotNull { ch ->
        load(ch).takeIf { it.isNotEmpty() }?.let { Conversation(ch, it.size, it.last().at) }
    }.sortedByDescending { it.lastAt }

    /** Deletes one channel's conversation and its files. */
    @Synchronized fun forget(channel: Int) {
        read(channel).forEach { drop(it) }
        file(channel).delete()
    }

    /** «Borrar todo»: every conversation and every file. */
    @Synchronized fun forgetAll() {
        dir.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
        files.listFiles()?.forEach { it.delete() }
    }

    /** Applies the expiry to every channel (on start and when it changes). */
    @Synchronized fun prune() {
        for (ch in Channels.FIRST..Channels.LAST) {
            if (!file(ch).exists()) continue
            val all = read(ch)
            val (keep, old) = all.partition { fresh(it) }
            if (old.isEmpty()) continue
            old.forEach { drop(it) }
            if (keep.isEmpty()) file(ch).delete() else write(ch, keep)
        }
    }

    private fun fresh(l: ChatLine) = now() - l.at < expiryDays * DAY
    private fun drop(l: ChatLine) { l.file?.takeIf { ID.matches(it) }?.let { File(files, it).delete() } }
    private fun file(channel: Int) = File(dir, "ch$channel.bin")

    private fun read(channel: Int): List<ChatLine> {
        val f = file(channel)
        if (!f.isFile) return emptyList()
        val plain = sealer.open(f.readBytes()) ?: return emptyList()
        val a = runCatching { JSONArray(String(plain)) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { runCatching { fromJson(a.getJSONObject(it)) }.getOrNull() }
    }

    private fun write(channel: Int, lines: List<ChatLine>) {
        val tmp = File(dir, "ch$channel.tmp")
        tmp.writeBytes(sealer.seal(JSONArray(lines.map(::toJson)).toString().toByteArray()))
        tmp.renameTo(file(channel))
    }

    companion object {
        const val DAY = 24L * 60 * 60 * 1000
        val EXPIRY_CHOICES = listOf(1, 7, 30, 365)
        const val DEFAULT_EXPIRY = 30
        const val MAX_LINES = 500
        /** All saved voice notes together; past this the oldest go first. */
        const val MAX_FILES_BYTES = 20L * 1024 * 1024
        private val ID = Regex("[0-9a-f-]{36}")

        fun toJson(l: ChatLine): JSONObject = JSONObject().put("at", l.at).put("from", l.from).put("text", l.text)
            .put("mine", l.mine).put("s", l.voiceSeconds).put("k", l.kind.name).put("id", l.fromId)
            .put("b", l.bytes).put("i", l.id).put("st", l.state.name).apply { l.file?.let { put("f", it) } }

        fun fromJson(o: JSONObject) = ChatLine(o.getLong("at"), o.getString("from"), o.optString("text"),
            o.optBoolean("mine"), o.optInt("s"), Kind.valueOf(o.optString("k", Kind.TEXT.name)), o.optString("id"),
            o.optString("f").takeIf { it.isNotEmpty() }, o.optInt("b"), o.optString("i"),
            runCatching { Delivery.valueOf(o.optString("st", Delivery.NONE.name)) }.getOrDefault(Delivery.NONE))
    }
}
