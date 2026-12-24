package com.khodroyar.app.workreport

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/** App-private target for a system-camera capture (cache/scanner-capture, FileProvider). */
object ReportCapture {
    fun newFile(context: Context): File {
        val dir = File(context.cacheDir, "scanner-capture").also { it.mkdirs() }
        // A capture that was never imported (process death, cancelled camera) is stale after a day.
        dir.listFiles().orEmpty().filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }.forEach { it.delete() }
        return File(dir, "capture-${UUID.randomUUID()}.jpg")
    }

    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
}
