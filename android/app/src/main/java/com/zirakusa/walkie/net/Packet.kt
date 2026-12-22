package com.zirakusa.walkie.net

import org.json.JSONObject
import java.nio.ByteBuffer

/** What a chat line is: a text, a live push-to-talk turn, a voice note, an image or a call. */
enum class Kind { TEXT, VOICE, NOTE, IMAGE, CALL }

/**
 * One line of the chat. [voiceSeconds]: length of a live turn, a voice note or a call. [file]: the encrypted
 * attachment (image or note) in [History]. [fromId]: the sender's device id (for aliases); [text] of a CALL is its
 * outcome (see [CallEnd]).
 */
data class ChatLine(val at: Long, val from: String, val text: String, val mine: Boolean, val voiceSeconds: Int = 0,
    val kind: Kind = if (voiceSeconds > 0) Kind.VOICE else Kind.TEXT, val fromId: String = "", val file: String? = null,
    val bytes: Int = 0, val id: String = "", val state: Delivery = Delivery.NONE)

/** What happened to a text, note or photo this phone sent: on its way, handed to the radio, or failed (retry). */
enum class Delivery { NONE, SENDING, SENT, FAILED }

/** Who may call this phone. */
enum class CallPolicy(val code: String) {
    EVERYONE("everyone"), FAVORITES("favorites"), NOBODY("nobody");
    companion object { fun of(code: String?) = entries.firstOrNull { it.code == code } }
}

/**
 * What each phone says about itself right after connecting (JSON packet "hello"): its public key and a fresh
 * [challenge] for this connection, which the other phone must sign ([Identity]); Opus, who may call it, version.
 */
data class Hello(val pub: String, val challenge: String, val opus: Boolean, val calls: CallPolicy, val app: Int)

/** A call control message: [op] is one of [CallOp]; [why] says why a decline happened. */
data class CallMsg(val op: String, val id: String, val why: String = "")

object CallOp {
    const val INVITE = "invite"; const val ACCEPT = "accept"; const val DECLINE = "decline"
    const val CANCEL = "cancel"; const val HANGUP = "hangup"
    val all = setOf(INVITE, ACCEPT, DECLINE, CANCEL, HANGUP)
}

/** Everything a BYTES payload can carry. */
sealed interface Incoming {
    data class Text(val text: String) : Incoming
    data class Hi(val hello: Hello) : Incoming
    data class Proof(val signature: ByteArray) : Incoming {
        override fun equals(other: Any?) = other is Proof && other.signature.contentEquals(signature)
        override fun hashCode() = signature.contentHashCode()
    }
    data class Call(val msg: CallMsg) : Incoming
    data class Ping(val n: Long) : Incoming
    data class Pong(val n: Long) : Incoming
    data class Audio(val packet: AudioPacket) : Incoming
    data class Media(val media: MediaPacket) : Incoming
}

/**
 * What travels between phones as a BYTES payload. JSON (starts with `{`): `{"v":1,"t":"msg","text":"…"}`, `hello`,
 * `call`, `ping`/`pong`. Binary: call audio ([AudioPacket]) and images or voice notes ([MediaPacket]). The sender's name
 * is the Nearby endpoint name, never taken from the packet, so nobody can write in another person's name. Live
 * push-to-talk goes as a STREAM payload (see [Voice]). Pure: tested on the JVM.
 */
object Packet {
    const val MAX_TEXT = 1000
    const val MAX_BYTES = 8 * 1024
    /** Version of this app's protocol, told in [Hello]: 2 = calls, images, voice notes (0.1.0 sent no hello). */
    const val APP = 2

    fun message(text: String): ByteArray = json("msg").put("text", clean(text)).toString().toByteArray()

    fun hello(h: Hello): ByteArray = json("hello").put("pub", h.pub).put("ch", h.challenge).put("opus", h.opus)
        .put("calls", h.calls.code).put("app", h.app).toString().toByteArray()

    fun proof(signature: ByteArray): ByteArray =
        json("proof").put("sig", java.util.Base64.getEncoder().encodeToString(signature)).toString().toByteArray()

    fun call(m: CallMsg): ByteArray = json("call").put("op", m.op).put("call", m.id)
        .apply { if (m.why.isNotEmpty()) put("why", m.why) }.toString().toByteArray()

    fun ping(n: Long): ByteArray = json("ping").put("n", n).toString().toByteArray()
    fun pong(n: Long): ByteArray = json("pong").put("n", n).toString().toByteArray()

    private fun json(type: String) = JSONObject().put("v", 1).put("t", type)

    /** The text of a message packet; null for anything else (unknown, too big, broken, empty). */
    fun text(bytes: ByteArray?): String? = (read(bytes) as? Incoming.Text)?.text

    /** Any packet; null when unknown, too big or broken. */
    fun read(bytes: ByteArray?): Incoming? {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_PACKET) return null
        when (bytes[0]) {
            AudioPacket.TAG -> return AudioPacket.decode(bytes)?.let(Incoming::Audio)
            MediaPacket.TAG -> return MediaPacket.decode(bytes)?.let(Incoming::Media)
        }
        if (bytes.size > MAX_BYTES) return null
        val o = runCatching { JSONObject(String(bytes)) }.getOrNull() ?: return null
        if (o.optInt("v") != 1) return null
        return when (o.optString("t")) {
            "msg" -> clean(o.optString("text")).takeIf { it.isNotEmpty() }?.let(Incoming::Text)
            "hello" -> Incoming.Hi(Hello(base64(o.optString("pub"), 300), base64(o.optString("ch"), 40), o.optBoolean("opus"),
                CallPolicy.of(o.optString("calls")) ?: CallPolicy.NOBODY, o.optInt("app", 1).coerceIn(1, 99)))
            "proof" -> runCatching { java.util.Base64.getDecoder().decode(base64(o.optString("sig"), 300)) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let(Incoming::Proof)
            "call" -> {
                val op = o.optString("op"); val id = device(o.optString("call"))
                if (op !in CallOp.all || id.isEmpty()) null
                else Incoming.Call(CallMsg(op, id, o.optString("why").filter(Char::isLetter).take(12)))
            }
            "ping" -> Incoming.Ping(o.optLong("n"))
            "pong" -> Incoming.Pong(o.optLong("n"))
            else -> null
        }
    }

    /** Base64 text from another phone: only base64 characters, at most [max]. */
    fun base64(raw: String, max: Int): String = raw.filter { it.isLetterOrDigit() || it in "+/=" }.take(max)

    /** The biggest packet read at all (a voice note plus its header); anything bigger is dropped before parsing. */
    const val MAX_PACKET = MediaPacket.MAX_NOTE + 1024

    /** Ids from other phones: letters, digits and dashes, at most 40. */
    fun device(raw: String): String = raw.filter { it.isLetterOrDigit() || it == '-' }.take(40)

    /** No control characters (but new lines), trimmed, at most [MAX_TEXT] characters. */
    fun clean(text: String): String =
        text.filter { it == '\n' || !it.isISOControl() }.trim().take(MAX_TEXT)

    /** A name others see: letters, digits, spaces and . _ -, 1 to 24 characters; else [fallback]. */
    fun name(raw: String, fallback: String): String =
        raw.filter { it.isLetterOrDigit() || it in " ._-" }.trim().take(24).ifEmpty { fallback }
}

/**
 * Call audio: `[0xA7][codec][seq u16][n u8]` then n frames as `[len u16][bytes]`. One packet carries about 100 ms, so
 * a late one can be dropped instead of piling up delay ([JitterGate]).
 */
data class AudioPacket(val opus: Boolean, val seq: Int, val frames: List<ByteArray>) {
    fun encode(): ByteArray {
        val size = 5 + frames.sumOf { 2 + it.size }
        val b = ByteBuffer.allocate(size).put(TAG).put(if (opus) 1 else 0).putShort(seq.toShort()).put(frames.size.toByte())
        frames.forEach { b.putShort(it.size.toShort()).put(it) }
        return b.array()
    }

    override fun equals(other: Any?) = other is AudioPacket && other.opus == opus && other.seq == seq &&
        other.frames.size == frames.size && frames.indices.all { other.frames[it].contentEquals(frames[it]) }
    override fun hashCode() = seq

    companion object {
        const val TAG: Byte = 0xA7.toByte()
        const val MAX = 64 * 1024

        fun decode(bytes: ByteArray): AudioPacket? = runCatching {
            if (bytes.size > MAX || bytes.size < 5 || bytes[0] != TAG) return null
            val b = ByteBuffer.wrap(bytes, 1, bytes.size - 1)
            val opus = when (b.get().toInt()) { 0 -> false; 1 -> true; else -> return null }
            val seq = b.short.toInt() and 0xFFFF
            val n = b.get().toInt() and 0xFF
            val frames = List(n) { val len = b.short.toInt() and 0xFFFF; ByteArray(len).also { b.get(it) } }
            if (b.hasRemaining()) null else AudioPacket(opus, seq, frames)
        }.getOrNull()
    }
}

/**
 * An image or a voice note: `[0xA8][kind][meta length u16][meta JSON][data]`. Meta: `{"mime":…,"s":seconds}`.
 * Images up to [MAX_IMAGE], notes up to [MAX_NOTE]; bigger ones are refused.
 */
data class MediaPacket(val note: Boolean, val mime: String, val seconds: Int, val data: ByteArray) {
    fun encode(): ByteArray {
        val meta = JSONObject().put("mime", mime).put("s", seconds).toString().toByteArray()
        return ByteBuffer.allocate(4 + meta.size + data.size).put(TAG).put(if (note) NOTE else IMAGE)
            .putShort(meta.size.toShort()).put(meta).put(data).array()
    }

    override fun equals(other: Any?) = other is MediaPacket && other.note == note && other.mime == mime &&
        other.seconds == seconds && other.data.contentEquals(data)
    override fun hashCode() = data.contentHashCode()

    companion object {
        const val TAG: Byte = 0xA8.toByte()
        private const val IMAGE: Byte = 'I'.code.toByte()
        private const val NOTE: Byte = 'N'.code.toByte()
        /** Both far under [NEARBY_MAX_BYTES], so an image or a note always fits in one BYTES payload. */
        const val MAX_IMAGE = 96 * 1024
        const val MAX_NOTE = 256 * 1024
        val IMAGE_TYPES = setOf("image/jpeg", "image/webp", "image/png")
        val NOTE_TYPES = setOf("audio/ogg", "audio/mp4")

        fun decode(bytes: ByteArray): MediaPacket? = runCatching {
            if (bytes.size < 4 || bytes[0] != TAG) return null
            val note = when (bytes[1]) { NOTE -> true; IMAGE -> false; else -> return null }
            val metaLen = ByteBuffer.wrap(bytes, 2, 2).short.toInt() and 0xFFFF
            if (metaLen > 512 || 4 + metaLen > bytes.size) return null
            val size = bytes.size - 4 - metaLen // checked before anything is copied
            if (size <= 0 || size > (if (note) MAX_NOTE else MAX_IMAGE)) return null
            val meta = JSONObject(String(bytes, 4, metaLen))
            val mime = meta.optString("mime")
            val seconds = meta.optInt("s")
            val ok = if (note) mime in NOTE_TYPES && seconds in 1..Notes.MAX_SECONDS else mime in IMAGE_TYPES
            if (!ok) null else MediaPacket(note, mime, if (note) seconds else 0, bytes.copyOfRange(4 + metaLen, bytes.size))
        }.getOrNull()
    }
}

/** The channels: each is its own Nearby service, so phones on different channels never see each other. */
object Channels {
    const val FIRST = 1
    const val LAST = 16
    fun valid(n: Int) = n in FIRST..LAST
    fun serviceId(n: Int): String { require(valid(n)) { "Channel must be $FIRST..$LAST" }; return "com.zirakusa.walkie.ch$n" }
}
