package com.g8row.photosbackup.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small on-device ring buffer of what the app did, shown in Activity and
 * included in the diagnostic report. Never records tokens or the account email.
 */
object EventLog {
    private const val MAX_LINES = 300
    private var file: File? = null
    private val format = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun init(context: Context) {
        file = File(context.applicationContext.filesDir, "events.log")
    }

    @Synchronized
    fun record(tag: String, message: String) {
        val f = file ?: return
        val line = "${format.format(Date())} [$tag] ${message.replace('\n', ' ')}"
        val lines = if (f.exists()) f.readLines() else emptyList()
        f.writeText((lines + line).takeLast(MAX_LINES).joinToString("\n") + "\n")
    }

    @Synchronized
    fun recent(limit: Int = 100): List<String> {
        val f = file ?: return emptyList()
        if (!f.exists()) return emptyList()
        return f.readLines().takeLast(limit).reversed()
    }

    @Synchronized
    fun clear() {
        file?.delete()
    }
}
