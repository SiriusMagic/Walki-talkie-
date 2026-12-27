package com.zirakusa.walkie.net

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The audio of a live call: both microphones open at once (full duplex), in communication mode with audio focus. The voice
 * is cleaned by [Cleaner], or by the phone's own echo canceller, noise suppressor and gain control where it has them when
 * [ownCleaning] is off or cannot run; never by both. Every ~100 ms of voice goes
 * out as one numbered [AudioPacket] through [send] (which drops it when the link is backed up: [SendWindow]); what
 * arrives passes the [JitterGate] and a short queue, so the delay never grows. Nothing is recorded to storage.
 */
class CallAudio(context: Context, private val opus: Boolean, private val ownCleaning: Boolean, private val send: (ByteArray) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val running = AtomicBoolean(false)
    private val queue = LinkedBlockingQueue<AudioPacket>(QUEUE)
    private val gate = JitterGate()
    private var focus: AudioFocusRequest? = null
    /** Opened with the call and closed when its two threads have ended. */
    @Volatile private var cleaner: Cleaner? = null
    private val threads = AtomicInteger(0)
    @Volatile var speaker = false; private set
    @Volatile var muted = false
    /** Another app took the audio (a phone call, an alarm): microphone and playback wait until it gives it back. */
    @Volatile var paused = false; private set
    private val onFocus = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { paused = true; queue.clear() }
            AudioManager.AUDIOFOCUS_GAIN -> paused = false
        }
        onPause(paused)
    }
    /** Told when [paused] changes (for the screen). */
    var onPause: (Boolean) -> Unit = {}

    /** «Señal débil»: several recent packets came late or were lost. */
    val weak: Boolean get() = gate.weak

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(onFocus).build()
            .also { if (audio.requestAudioFocus(it) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { paused = true; onPause(true) } }
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        cleaner = if (ownCleaning) Cleaner.open() else null
        threads.set(2)
        Thread({ try { capture() } finally { ended() } }, "call-mic").start()
        Thread({ try { playback() } finally { ended() } }, "call-play").start()
    }

    private fun ended() { if (threads.decrementAndGet() == 0) { cleaner?.close(); cleaner = null } }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        queue.clear()
        setSpeaker(false)
        audio.mode = AudioManager.MODE_NORMAL
        focus?.let(audio::abandonAudioFocusRequest)
    }

    fun receive(packet: AudioPacket) {
        if (!running.get() || paused || !gate.accept(packet.seq, System.currentTimeMillis())) return
        if (!queue.offer(packet)) { queue.poll(); queue.offer(packet) } // full: drop the oldest, keep it live
    }

    @Suppress("DEPRECATION") // isSpeakerphoneOn is the only way before Android 12
    fun setSpeaker(on: Boolean) {
        speaker = on
        if (Build.VERSION.SDK_INT >= 31) {
            if (on) audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let(audio::setCommunicationDevice)
            else audio.clearCommunicationDevice()
        } else audio.isSpeakerphoneOn = on
    }

    private fun capture() {
        val rec = runCatching { Voice.recorder() }.getOrNull() ?: return
        val effects = listOfNotNull(
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId) else null,
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId) else null,
            if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(rec.audioSessionId) else null)
        // Turned off too, not just left alone: some phones start with them on.
        val clean = cleaner
        effects.forEach { runCatching { it.enabled = clean == null } }
        val encoder = if (opus) runCatching { Opus.Encoder() }.getOrNull() else null
        val frame = ByteArray(Opus.FRAME_BYTES)
        val batch = ArrayList<ByteArray>()
        var seq = 0
        var frames = 0
        try {
            rec.startRecording()
            clean?.restart()
            while (running.get()) {
                val n = rec.read(frame, 0, frame.size)
                if (n <= 0) break
                if (paused) { frames = 0; batch.clear(); clean?.restart(); continue } // nothing goes out while another call has the audio
                clean?.heard(frame, n) // also while muted, so it keeps knowing the echo
                if (muted) frame.fill(0, 0, n)
                if (encoder != null) batch += encoder.encode(frame, n) else batch += frame.copyOf(n)
                if (++frames >= FRAMES_PER_PACKET) {
                    frames = 0
                    if (batch.isNotEmpty()) send(AudioPacket(encoder != null, seq, batch.toList()).encode())
                    seq = (seq + 1) and 0xFFFF; batch.clear()
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { rec.stop() }; rec.release(); encoder?.close(); effects.forEach { it.release() }
        }
    }

    private fun playback() {
        var decoder: Opus.Decoder? = null
        var track: android.media.AudioTrack? = null
        var trackRate = 0
        try {
            while (running.get()) {
                val p = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                for (f in p.frames) {
                    val (pcm, rate, ch) = if (p.opus) {
                        val d = decoder ?: runCatching { Opus.Decoder() }.getOrNull()?.also { decoder = it } ?: continue
                        // A broken packet must not end the call: drop it and start the decoder again.
                        val out = runCatching { d.decode(f) }.getOrElse { d.close(); decoder = null; continue }
                        Triple(out, d.rate, d.channels)
                    } else Triple(f, Voice.RATE, 1)
                    if (pcm.isEmpty()) continue
                    if (track == null || trackRate != rate * ch) {
                        track?.release()
                        track = Voice.track(rate, ch, voiceCall = true).also { it.play() }; trackRate = rate * ch
                    }
                    cleaner?.playing(pcm, rate, ch)
                    track.write(pcm, 0, pcm.size)
                }
            }
        } catch (_: Exception) {
        } finally {
            track?.let { runCatching { it.stop() }; it.release() }; decoder?.close()
        }
    }

    companion object {
        /** 5 × 20 ms frames = 100 ms per packet ([JitterGate.FRAME_MS]). */
        const val FRAMES_PER_PACKET = 5
        private const val QUEUE = 4
    }
}
