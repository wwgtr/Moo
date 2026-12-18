package com.wwgtr.moo

import android.content.Context
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel { INFO, REQ, RESP, WARN, ERROR }

data class LogEntry(val time: Long, val level: LogLevel, val title: String, val detail: String) {
    fun timeStr(): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(time))
}

/** In-app activity log of every network request/response so issues can be shared and diagnosed. */
object OperationLog {
    private const val MAX = 4000
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    @Synchronized
    fun add(level: LogLevel, title: String, detail: String = "") {
        val list = ArrayList(_entries.value)
        list.add(LogEntry(System.currentTimeMillis(), level, title, detail))
        while (list.size > MAX) list.removeAt(0)
        _entries.value = list
    }

    fun clear() { _entries.value = emptyList(); add(LogLevel.INFO, "— log cleared —") }

    fun fullText(): String = buildString {
        append("Moo v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})\n\n")
        _entries.value.forEach {
            append("[${it.timeStr()}] ${it.level} ${it.title}\n")
            if (it.detail.isNotBlank()) append(it.detail.trimEnd()).append("\n")
            append("\n")
        }
    }

    fun exportIntent(ctx: Context): android.content.Intent {
        val file = File(ctx.cacheDir, "moo-log-${System.currentTimeMillis()}.txt")
        file.writeText(fullText())
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        return android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, "Moo activity log")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
