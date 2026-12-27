package com.zirakusa.walkie.net

/**
 * Cleans the voice of one call the same way on every phone: takes out the echo and part of the noise and evens the volume
 * (Rust engine in `android/motor`, on Sonora: WebRTC's audio processing). 16-bit PCM. The playback thread gives it what is
 * about to sound and the microphone thread what it heard, one at a time. If it fails, the voice goes on as it was.
 */
class Cleaner private constructor(private var handle: Long) : AutoCloseable {
    /** What is about to sound, just before writing it to the loudspeaker. */
    @Synchronized fun playing(pcm: ByteArray, rate: Int, channels: Int): Boolean = handle != 0L && altavoz(handle, pcm, pcm.size, rate, channels)

    /** Cleans the first [length] bytes heard by the microphone (16 kHz mono), in place. */
    @Synchronized fun heard(pcm: ByteArray, length: Int): Boolean = handle != 0L && microfono(handle, pcm, length)

    /** The microphone starts now, or comes back from a pause. */
    @Synchronized fun restart() { if (handle != 0L) olvida(handle) }

    @Synchronized override fun close() { if (handle != 0L) cierra(handle); handle = 0 }

    companion object {
        /** The engine is in this phone's architecture. */
        val available: Boolean by lazy { try { System.loadLibrary("walkie_motor"); true } catch (_: UnsatisfiedLinkError) { false } }

        /** null when the phone cannot run it: then the phone's own effects do what they can. */
        fun open(): Cleaner? = if (available) abre().takeIf { it != 0L }?.let(::Cleaner) else null

        @JvmStatic private external fun abre(): Long
        @JvmStatic private external fun altavoz(n: Long, pcm: ByteArray, bytes: Int, ritmo: Int, canales: Int): Boolean
        @JvmStatic private external fun microfono(n: Long, pcm: ByteArray, bytes: Int): Boolean
        @JvmStatic private external fun olvida(n: Long)
        @JvmStatic private external fun cierra(n: Long)
    }
}
