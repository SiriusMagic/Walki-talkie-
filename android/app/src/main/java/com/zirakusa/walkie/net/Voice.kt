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
 * Push-to-talk audio: 16 kHz mono 16-bit PCM, written to the Nearby stream while the button is held and played on
 * the other phones as it arrives. No file is saved on either side.
 */
object Voice {
    const val RATE = 16_000
    private const val BYTES_PER_SECOND = RATE * 2
    private val inFormat = AudioFormat.CHANNEL_IN_MONO
    private val outFormat = AudioFormat.CHANNEL_OUT_MONO
    private const val PCM = AudioFormat.ENCODING_PCM_16BIT

    /** Records into [out] until [talking] is false; the seconds sent. The caller checked RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    fun record(out: OutputStream, talking: () -> Boolean): Int {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, inFormat, PCM), 2048)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, inFormat, PCM, size * 2)
        val buffer = ByteArray(size)
        var total = 0L
        try {
            rec.startRecording()
            while (talking() && total < MAX_SECONDS * BYTES_PER_SECOND) {
                val n = rec.read(buffer, 0, buffer.size)
                if (n <= 0) break
                out.write(buffer, 0, n); out.flush(); total += n
            }
        } finally {
            runCatching { rec.stop() }; rec.release(); runCatching { out.close() }
        }
        return seconds(total)
    }

    /** Plays [input] on the loudspeaker until it ends; the seconds heard. */
    fun play(input: InputStream): Int {
        val size = maxOf(AudioTrack.getMinBufferSize(RATE, outFormat, PCM), 2048)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(outFormat).setEncoding(PCM).build())
            .setBufferSizeInBytes(size * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
        val buffer = ByteArray(size)
        var total = 0L
        try {
            track.play()
            while (total < MAX_SECONDS * BYTES_PER_SECOND) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n > 0) { track.write(buffer, 0, n); total += n }
            }
        } finally {
            runCatching { track.stop() }; track.release(); runCatching { input.close() }
        }
        return seconds(total)
    }

    fun seconds(bytes: Long): Int = ((bytes + BYTES_PER_SECOND / 2) / BYTES_PER_SECOND).toInt()

    /** One turn lasts at most this long, like a real walkie-talkie. */
    const val MAX_SECONDS = 60
}
