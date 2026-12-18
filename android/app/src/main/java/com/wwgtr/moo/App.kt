package com.wwgtr.moo

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        installCrashHandler(this)
    }

    private fun installCrashHandler(ctx: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { CrashLogger.save(ctx, thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }
}

/** Writes a crash report (stack trace + recent activity log) to Downloads/Moo so it can be shared. */
object CrashLogger {
    fun save(ctx: Context, thread: Thread, throwable: Throwable) {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "Moo-crash-$ts.txt"
        val sw = java.io.StringWriter()
        throwable.printStackTrace(java.io.PrintWriter(sw))
        val text = buildString {
            append("Moo crash report\n")
            append("version: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})\n")
            append("time: ${Date()}\n")
            append("thread: ${thread.name}\n")
            append("device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n\n")
            append("=== EXCEPTION ===\n")
            append(sw.toString())
            append("\n=== ACTIVITY LOG ===\n")
            append(OperationLog.fullText())
        }
        writeToDownloads(ctx, name, text)
    }

    fun writeToDownloads(ctx: Context, name: String, text: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Moo")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return false
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } ?: return false
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Moo")
            dir.mkdirs()
            File(dir, name).writeText(text)
        }
        true
    }.getOrDefault(false)
}
