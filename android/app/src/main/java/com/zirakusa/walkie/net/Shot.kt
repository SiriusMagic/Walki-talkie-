package com.zirakusa.walkie.net

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * A photo taken now, with the phone's own camera app (so no camera permission). It writes to one private file, which is
 * deleted as soon as the photo is compressed; the name is fixed so it is found even if Android closed the app meanwhile.
 */
object Shot {
    private const val OLD_MS = 10 * 60_000L
    private fun file(context: Context) = File(File(context.cacheDir, "shots").apply { mkdirs() }, "shot.jpg")

    fun uri(context: Context): Uri = FileProvider.getUriForFile(context, "${context.packageName}.shots", file(context))
    fun delete(context: Context) { file(context).delete() }
    /** One left behind by a crash. A recent one may be the camera's, still on its way. */
    fun sweep(context: Context, now: Long = System.currentTimeMillis()) { file(context).let { if (now - it.lastModified() > OLD_MS) it.delete() } }
}
