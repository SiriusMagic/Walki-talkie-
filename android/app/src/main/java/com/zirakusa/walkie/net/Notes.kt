package com.zirakusa.walkie.net

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Voice notes: hold to record, release to send, slide up to cancel; [MIN_MS] to [MAX_SECONDS] s. Opus in Ogg at
 * 16 kHz from Android 10, AAC in MP4 before (both play on every phone). The recording goes to a temporary file in the
 * app's private cache, is sealed into [History] and the file is deleted at once.
 */
class Notes(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    val recording get() = recorder != null

    /** Microphone level 0..1 since the last call, for the bar shown while recording. */
    fun level(): Float = (runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0) / 32767f).coerceIn(0f, 1f)

    /** Starts recording; false when the microphone could not open. The caller checked RECORD_AUDIO. */
    fun start(onMax: () -> Unit): Boolean {
        if (recorder != null) return false
        val f = File.createTempFile("note", ".tmp", context.cacheDir)
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            if (Build.VERSION.SDK_INT >= 29) {
                r.setOutputFormat(MediaRecorder.OutputFormat.OGG); r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                r.setAudioEncodingBitRate(Opus.BITRATE)
            } else {
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(24_000)
            }
            r.setAudioSamplingRate(Voice.RATE); r.setAudioChannels(1)
            r.setMaxDuration(MAX_SECONDS * 1000)
            r.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onMax() }
            r.setOutputFile(f.absolutePath)
            r.prepare(); r.start()
            recorder = r; file = f; startedAt = System.currentTimeMillis()
            true
        }.getOrElse { r.release(); f.delete(); false }
    }

    /** Stops; the note, or null when cancelled, too short (under [MIN_MS]) or broken. The temporary file is deleted. */
    fun stop(cancel: Boolean): MediaPacket? {
        val r = recorder ?: return null
        val f = file
        recorder = null; file = null
        val ms = System.currentTimeMillis() - startedAt
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        val data = if (ok && !cancel && ms >= MIN_MS) f?.takeIf { it.length() in 1..MediaPacket.MAX_NOTE }?.readBytes() else null
        f?.delete()
        val seconds = seconds(ms)
        val mime = if (Build.VERSION.SDK_INT >= 29) "audio/ogg" else "audio/mp4"
        return data?.let { MediaPacket(note = true, mime = mime, seconds = seconds, data = it) }
    }

    companion object {
        const val MAX_SECONDS = 60
        const val MIN_MS = 1000L

        /** Whole seconds, rounded, 1 to [MAX_SECONDS]. Pure. */
        fun seconds(ms: Long): Int = ((ms + 500) / 1000).toInt().coerceIn(1, MAX_SECONDS)

        private var player: MediaPlayer? = null

        /** Deletes temporary recordings left by a crash or a kill (they are plain audio, so they must not stay). */
        fun sweep(cache: File) { cache.listFiles { f -> f.name.startsWith("note") && f.name.endsWith(".tmp") }?.forEach { it.delete() } }

        /** Plays a note from memory (decrypted bytes; never written out in plain). Stops the one playing. */
        fun play(bytes: ByteArray, done: () -> Unit = {}) {
            stopPlaying()
            val p = MediaPlayer()
            runCatching {
                p.setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                p.setDataSource(Memory(bytes))
                p.setOnCompletionListener { stopPlaying(); done() }
                p.prepare(); p.start()
                player = p
            }.onFailure { p.release(); done() }
        }

        fun stopPlaying() { player?.let { runCatching { it.stop() }; it.release() }; player = null }
    }

    private class Memory(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val n = minOf(size.toLong(), data.size - position).toInt()
            System.arraycopy(data, position.toInt(), buffer, offset, n)
            return n
        }
        override fun getSize() = data.size.toLong()
        override fun close() = Unit
    }
}
