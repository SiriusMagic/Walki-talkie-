package com.zirakusa.walkie.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream

/**
 * Images: the person picks one with Android's photo picker (no storage permission). It is read at most [MAX_SIDE] px
 * on its long side and re-encoded as JPEG, lowering quality and then size until it is under [TARGET] bytes (cap
 * [MediaPacket.MAX_IMAGE]). Re-encoding also drops the photo's metadata (EXIF, including any GPS position).
 */
object Images {
    const val MAX_SIDE = 1280
    const val TARGET = 60 * 1024
    /** Received images bigger than this on either side are not decoded (a tiny file can claim a huge picture). */
    const val MAX_DECODE_SIDE = 4096

    fun compress(context: Context, uri: Uri): ByteArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE) }
        var bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val orientation = context.contentResolver.openInputStream(uri)?.use {
            runCatching { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrNull()
        } ?: ExifInterface.ORIENTATION_NORMAL
        bmp = upright(bmp, orientation)
        var side = MAX_SIDE
        while (side >= 240) {
            bmp = fit(bmp, side)
            for (q in QUALITIES) {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, q, out)
                if (out.size() <= TARGET) return out.toByteArray()
            }
            side = side * 3 / 4
        }
        null
    }.getOrNull()

    /** Decodes a received or saved image for the screen; null when broken or too big. */
    fun decode(bytes: ByteArray, maxSide: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..MAX_DECODE_SIDE || bounds.outHeight !in 1..MAX_DECODE_SIDE) return null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) })
    }.getOrNull()

    /** The largest power of two that keeps the long side at or above [max] (BitmapFactory's cheap first step). Pure. */
    fun sampleSize(width: Int, height: Int, max: Int): Int {
        var s = 1
        while (maxOf(width, height) / (s * 2) >= max) s *= 2
        return s
    }

    /** Width and height scaled so the long side is at most [max]. Pure. */
    fun fitted(width: Int, height: Int, max: Int): Pair<Int, Int> {
        val long = maxOf(width, height)
        if (long <= max) return width to height
        return (width.toLong() * max / long).toInt().coerceAtLeast(1) to (height.toLong() * max / long).toInt().coerceAtLeast(1)
    }

    /** Degrees to turn and whether to mirror, for an EXIF orientation (1–8); anything else: as it is. Pure. */
    fun turn(orientation: Int): Pair<Int, Boolean> = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0 to true
        ExifInterface.ORIENTATION_ROTATE_180 -> 180 to false
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180 to true
        ExifInterface.ORIENTATION_TRANSPOSE -> 90 to true
        ExifInterface.ORIENTATION_ROTATE_90 -> 90 to false
        ExifInterface.ORIENTATION_TRANSVERSE -> 270 to true
        ExifInterface.ORIENTATION_ROTATE_270 -> 270 to false
        else -> 0 to false
    }

    /** The picture as the camera meant it (re-encoding drops the EXIF tag, so the turn must be applied first). */
    private fun upright(b: Bitmap, orientation: Int): Bitmap {
        val (degrees, mirror) = turn(orientation)
        if (degrees == 0 && !mirror) return b
        val m = Matrix().apply { if (mirror) postScale(-1f, 1f); postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun fit(b: Bitmap, max: Int): Bitmap {
        val (w, h) = fitted(b.width, b.height, max)
        return if (w == b.width && h == b.height) b else b.scale(w, h)
    }

    private val QUALITIES = listOf(80, 65, 50, 40)
}
