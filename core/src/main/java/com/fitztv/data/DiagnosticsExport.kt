package com.fitztv.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Android side of Settings › Diagnostics: builds the device line and writes the report to Downloads. */
object DiagnosticsExport {
    fun report(context: Context, s: AppSettings, channelCount: Int): String {
        val app = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
            ?.let { "${context.packageName} ${it.versionName}" }
        return Diagnostics.report("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", app, s, channelCount)
    }

    /** Writes the report to Downloads (API 29+) or the app's files folder. Returns a place the user can find. */
    fun export(context: Context, s: AppSettings, channelCount: Int): String {
        val name = "FitzTV-diagnostic-${System.currentTimeMillis() / 1000}.txt"
        val text = Diagnostics.sanitize(report(context, s, channelCount))
        return runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
                "Saved to Downloads/$name"
            } else {
                val f = File(context.getExternalFilesDir(null) ?: context.filesDir, name)
                f.writeText(text)
                "Saved to ${f.absolutePath}"
            }
        }.getOrElse { "Export failed: ${it.javaClass.simpleName}" }
    }
}
