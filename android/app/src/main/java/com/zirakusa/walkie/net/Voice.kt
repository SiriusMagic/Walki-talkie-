package com.zirakusa.walkie.net

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.io.InputStream
import java.io.OutputStream

/**
 * Push-to-talk audio: 16 kHz mono 16-bit, compressed with Opus when this phone can and every listener can play it
 * ([Wire]), raw PCM otherwise. Written to the Nearby stream while the button is held and played on the other phones as
 * it arrives. Live turns are never saved on either side (voice notes are a separate thing: [Notes]).
 */
object Voice {
    const val RATE = 16_000
    private const val BYTES_PER_SECOND = RATE * 2
    private val inFormat = AudioFormat.CHANNEL_IN_MONO
    private const val PCM = AudioFormat.ENCODING_PCM_16BIT

    /**
     * Records into [out] until [talking] is false; the seconds sent. [header]: every listener runs 1.0.0 or later
     * (else raw PCM, which 0.1.0 understands). The caller checked RECORD_AUDIO.
     */
    fun record(out: OutputStream, header: Boolean, opus: Boolean, talking: () -> Boolean): Int {
        val useOpus = header && opus
        val encoder = if (useOpus) runCatching { Opus.Encoder() }.getOrNull() else null
        val rec = recorder()
        val frame = ByteArray(Opus.FRAME_BYTES)
        var total = 0L
        try {
            if (header) out.write(Wire.header(if (encoder != null) Wire.OPUS else Wire.PCM))
            rec.startRecording()
            while (talking() && total < MAX_SECONDS * BYTES_PER_SECOND) {
                val n = rec.read(frame, 0, frame.size)
                if (n <= 0) break
                if (encoder != null) encoder.encode(frame, n).forEach { Wire.writeFrame(out, it) } else out.write(frame, 0, n)
                out.flush(); total += n
            }
        } finally {
            runCatching { rec.stop() }; rec.release(); encoder?.close(); runCatching { out.close() }
        }
        return seconds(total)
    }

    /** Plays [input] on the loudspeaker until it ends; the seconds heard. */
    fun play(input: InputStream): Int {
        val first = ByteArray(Wire.HEADER_SIZE)
        val got = input.readNBytesCompat(first)
        val codec = Wire.codec(first)
        var total = 0L
        if (codec == Wire.OPUS) {
            var decoder = Opus.Decoder()
            var track: AudioTrack? = null
            try {
                var frames = 0
                while (frames < MAX_SECONDS * 50) {
                    val packet = Wire.readFrame(input) ?: break
                    frames++
                    // A broken packet is skipped (and the decoder restarted), not the end of the turn.
                    val pcm = runCatching { decoder.decode(packet) }.getOrElse { decoder.close(); decoder = Opus.Decoder(); continue }
                    if (pcm.isEmpty()) continue
                    val t = track ?: track(decoder.rate, decoder.channels, voiceCall = false).also { it.play(); track = it }
                    t.write(pcm, 0, pcm.size)
                }
                total = frames.toLong() * Opus.FRAME_BYTES
            } finally {
                track?.let { runCatching { it.stop() }; it.release() }; decoder.close(); runCatching { input.close() }
            }
            return seconds(total)
        }
        val t = track(RATE, 1, voiceCall = false)
        val buffer = ByteArray(4096)
        try {
            t.play()
            if (codec == null && got > 0) { t.write(first, 0, got); total += got } // 0.1.0: no header, all PCM
            while (total < MAX_SECONDS * BYTES_PER_SECOND) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n > 0) { t.write(buffer, 0, n); total += n }
            }
        } finally {
            runCatching { t.stop() }; t.release(); runCatching { input.close() }
        }
        return seconds(total)
    }

    /** The microphone for voice: echo cancelling and noise suppression where the phone has them. */
    @SuppressLint("MissingPermission")
    fun recorder(): AudioRecord {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, inFormat, PCM), 4096)
        return AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, inFormat, PCM, size * 2)
    }

    /** A playback track; [voiceCall] routes it like a phone call (earpiece unless the loudspeaker is on). */
    fun track(rate: Int, channels: Int, voiceCall: Boolean): AudioTrack {
        val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val size = maxOf(AudioTrack.getMinBufferSize(rate, mask, PCM), 4096)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(if (voiceCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(PCM).build())
            .setBufferSizeInBytes(size * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    private fun InputStream.readNBytesCompat(into: ByteArray): Int {
        var n = 0
        while (n < into.size) { val r = read(into, n, into.size - n); if (r < 0) break; n += r }
        return n
    }

    fun seconds(bytes: Long): Int = ((bytes + BYTES_PER_SECOND / 2) / BYTES_PER_SECOND).toInt()

    /** One turn lasts at most this long, like a real walkie-talkie. */
    const val MAX_SECONDS = 60
}
