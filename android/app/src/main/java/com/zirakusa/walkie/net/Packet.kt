package com.zirakusa.walkie.net

import org.json.JSONObject

/** One line of the chat: a text, or a voice turn ([voiceSeconds] > 0) that already played. */
data class ChatLine(val at: Long, val from: String, val text: String, val mine: Boolean, val voiceSeconds: Int = 0)

/**
 * What travels between phones as a BYTES payload: `{"v":1,"t":"msg","text":"…"}`. The sender's name is the Nearby
 * endpoint name, never taken from the packet, so nobody can write in another person's name. Voice goes as a STREAM
 * payload (raw PCM, see [Voice]), not through here. Pure: tested on the JVM.
 */
object Packet {
    const val MAX_TEXT = 1000
    const val MAX_BYTES = 8 * 1024

    fun message(text: String): ByteArray =
        JSONObject().put("v", 1).put("t", "msg").put("text", clean(text)).toString().toByteArray()

    /** The text of a message packet; null for anything else (unknown, too big, broken, empty). */
    fun text(bytes: ByteArray?): String? {
        if (bytes == null || bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val o = runCatching { JSONObject(String(bytes)) }.getOrNull() ?: return null
        if (o.optInt("v") != 1 || o.optString("t") != "msg") return null
        return clean(o.optString("text")).takeIf { it.isNotEmpty() }
    }

    /** No control characters (but new lines), trimmed, at most [MAX_TEXT] characters. */
    fun clean(text: String): String =
        text.filter { it == '\n' || !it.isISOControl() }.trim().take(MAX_TEXT)

    /** A name others see: letters, digits, spaces and . _ -, 1 to 24 characters; else [fallback]. */
    fun name(raw: String, fallback: String): String =
        raw.filter { it.isLetterOrDigit() || it in " ._-" }.trim().take(24).ifEmpty { fallback }
}

/** The channels: each is its own Nearby service, so phones on different channels never see each other. */
object Channels {
    const val FIRST = 1
    const val LAST = 16
    fun valid(n: Int) = n in FIRST..LAST
    fun serviceId(n: Int): String { require(valid(n)) { "Channel must be $FIRST..$LAST" }; return "com.zirakusa.walkie.ch$n" }
}
