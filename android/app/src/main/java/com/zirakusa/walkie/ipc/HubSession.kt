package com.zirakusa.walkie.ipc

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * The signed IPC session with Arka. Arka opens it with a fresh random key («handshake», over the
 * signature-protected Binder call); every «tool» request then carries a nonce, its time and an HMAC-SHA256 of both and the
 * request, and every answer comes back signed over the same nonce. A request with a wrong MAC, an old time (more than
 * [WINDOW] ms away) or a nonce already seen is refused. The key lives only in memory: a restarted app answers NO_SESSION
 * and Arka opens a new one. Pure (no Android), the same code as Stone's core. Copy of Arka's `familia` › hub module (and Stone's core); keep them equal.
 */
class HubSession(private val now: () -> Long = System::currentTimeMillis) {
    private var key: ByteArray? = null
    private val seen = LinkedHashSet<String>()

    val isOpen: Boolean @Synchronized get() = key != null

    /** Opens a new session with [keyBase64] (32 random bytes); false (and nothing changes) when it is not one. */
    @Synchronized fun open(keyBase64: String?): Boolean {
        val k = decode(keyBase64)?.takeIf { it.size == KEY_BYTES } ?: return false
        key = k; seen.clear()
        return true
    }

    @Synchronized fun close() { key = null; seen.clear() }

    /** Null when the request is genuine and fresh; else the error code (NO_SESSION, BAD_NONCE, STALE, REPLAY, BAD_MAC). */
    @Synchronized fun check(request: String, nonce: String?, at: Long, mac: String?): String? {
        val k = key ?: return "NO_SESSION"
        if (nonce == null || decode(nonce)?.size != NONCE_BYTES) return "BAD_NONCE"
        if (abs(now() - at) > WINDOW) return "STALE"
        if (nonce in seen) return "REPLAY"
        val given = decode(mac) ?: return "BAD_MAC"
        if (!MessageDigest.isEqual(given, hmac(k, request(nonce, at, request)))) return "BAD_MAC"
        seen += nonce
        if (seen.size > MAX_SEEN) seen.remove(seen.first())
        return null
    }

    /** The MAC of [response] to the request that carried [nonce]. */
    @Synchronized fun sign(nonce: String, response: String): String =
        encode(hmac(key ?: error("no session"), answer(nonce, response)))

    companion object {
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 16
        const val WINDOW = 60_000L
        private const val MAX_SEEN = 512

        fun request(nonce: String, at: Long, request: String) = "v2\n$nonce\n$at\n$request"
        fun answer(nonce: String, response: String) = "v2r\n$nonce\n$response"
        fun hmac(key: ByteArray, text: String): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(text.toByteArray())
        fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        fun decode(text: String?): ByteArray? = text?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
    }
}
