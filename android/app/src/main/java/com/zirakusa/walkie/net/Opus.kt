package com.zirakusa.walkie.net

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Opus voice through Android's own MediaCodec (encoder from Android 10, API 29; decoder on every version this app
 * runs on). 16 kHz mono at [BITRATE] bits/s: a 20 ms frame of 640 PCM bytes becomes ~40 bytes, about 1/16 of the
 * raw audio. Phones without the encoder send PCM as before ([Wire.PCM]).
 */
object Opus {
    const val MIME = "audio/opus"
    const val BITRATE = 16_000
    const val FRAME_BYTES = Voice.RATE / 50 * 2 // 20 ms of 16-bit mono

    private val format get() = MediaFormat.createAudioFormat(MIME, Voice.RATE, 1)
    private val codecs by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS) }

    /** This phone can compress with Opus. */
    val canEncode: Boolean by lazy {
        Build.VERSION.SDK_INT >= 29 && runCatching { codecs.findEncoderForFormat(format) != null }.getOrDefault(false)
    }

    /** This phone can play Opus (told to the others in [Hello.opus]). */
    val canDecode: Boolean by lazy {
        runCatching { codecs.findDecoderForFormat(format.apply { csd(this) }) != null }.getOrDefault(false)
    }

    private fun csd(f: MediaFormat) {
        f.setByteBuffer("csd-0", ByteBuffer.wrap(head()))
        f.setByteBuffer("csd-1", nanos(PRE_SKIP * 1_000_000_000L / 48_000))
        f.setByteBuffer("csd-2", nanos(80_000_000L))
    }

    /** RFC 7845 identification header for one channel at [Voice.RATE]: what the decoder needs to start. Pure. */
    fun head(): ByteArray = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).put("OpusHead".toByteArray())
        .put(1).put(1).putShort(PRE_SKIP.toShort()).putInt(Voice.RATE).putShort(0).put(0).array()

    private fun nanos(n: Long) = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(n).apply { flip() }

    private const val PRE_SKIP = 312

    /** Compresses 20 ms PCM frames; [encode] returns the Opus packets ready so far (zero or more). */
    class Encoder : AutoCloseable {
        private val codec = MediaCodec.createEncoderByType(MIME).apply {
            configure(format.apply { setInteger(MediaFormat.KEY_BIT_RATE, BITRATE) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        private val info = MediaCodec.BufferInfo()
        private var pts = 0L

        fun encode(pcm: ByteArray, length: Int = pcm.size): List<ByteArray> {
            val i = codec.dequeueInputBuffer(TIMEOUT_US)
            if (i >= 0) {
                codec.getInputBuffer(i)!!.apply { clear(); put(pcm, 0, length) }
                codec.queueInputBuffer(i, 0, length, pts, 0)
                pts += length / 2 * 1_000_000L / Voice.RATE
            }
            return drain(codec, info)
        }

        override fun close() { runCatching { codec.stop() }; codec.release() }
    }

    /** Plays back Opus packets as PCM (the decoder chooses the output rate: see [rate]). */
    class Decoder : AutoCloseable {
        private val codec = MediaCodec.createDecoderByType(MIME).apply { configure(format.apply { csd(this) }, null, null, 0); start() }
        private val info = MediaCodec.BufferInfo()
        private var pts = 0L
        /** Output sample rate, known after the first output (Android decodes Opus at 48 kHz). */
        var rate = 48_000; private set
        var channels = 1; private set

        fun decode(packet: ByteArray): ByteArray {
            val i = codec.dequeueInputBuffer(TIMEOUT_US)
            if (i >= 0) {
                codec.getInputBuffer(i)!!.apply { clear(); put(packet) }
                codec.queueInputBuffer(i, 0, packet.size, pts, 0)
                pts += 20_000
            }
            val out = java.io.ByteArrayOutputStream()
            drain(codec, info) { f -> rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                .forEach(out::write)
            return out.toByteArray()
        }

        override fun close() { runCatching { codec.stop() }; codec.release() }
    }

    private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, formatChanged: (MediaFormat) -> Unit = {}): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        while (true) {
            val o = codec.dequeueOutputBuffer(info, DRAIN_US)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> formatChanged(codec.outputFormat)
                o < 0 -> return out
                else -> {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val b = codec.getOutputBuffer(o)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        out += ByteArray(info.size).also { b.get(it) }
                    }
                    codec.releaseOutputBuffer(o, false)
                }
            }
        }
    }

    private const val TIMEOUT_US = 20_000L
    private const val DRAIN_US = 2_000L
}

/**
 * The push-to-talk stream. 1.0.0 starts it with [HEADER] (6 bytes, even, so a 0.1.0 phone that plays it as PCM only
 * hears three silent samples) and a codec byte; Opus packets then go as `[len u16][bytes]`. A stream without the
 * header is raw PCM from 0.1.0. Pure: tested on the JVM.
 */
object Wire {
    const val PCM: Byte = 0
    const val OPUS: Byte = 1
    private val MAGIC = byteArrayOf('W'.code.toByte(), 'K'.code.toByte(), 'V'.code.toByte(), 1)
    val HEADER_SIZE = MAGIC.size + 2

    fun header(codec: Byte): ByteArray = MAGIC + byteArrayOf(codec, 0)

    /** The codec of a stream from its first [HEADER_SIZE] bytes; null: no header (0.1.0 PCM). */
    fun codec(first: ByteArray): Byte? =
        if (first.size >= HEADER_SIZE && first.copyOf(MAGIC.size).contentEquals(MAGIC) && first[4] in PCM..OPUS) first[4] else null

    fun writeFrame(out: OutputStream, packet: ByteArray) {
        DataOutputStream(out).apply { writeShort(packet.size); write(packet) }
    }

    /** The next Opus packet; null at the end of the stream (or a broken length). */
    fun readFrame(input: InputStream): ByteArray? = runCatching {
        val d = DataInputStream(input)
        val n = d.readUnsignedShort()
        if (n == 0 || n > 4000) null else ByteArray(n).also { d.readFully(it) }
    }.getOrNull()
}
