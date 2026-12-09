package com.g8row.photosbackup.data

import android.content.Context
import com.g8row.photosbackup.gpmc.DailyUploadBudget

/**
 * Tracks bytes actually uploaded on the current local calendar day. Items Google
 * already had upload no file bytes and are not counted.
 */
class DailyUploadTracker(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("daily_budget", Context.MODE_PRIVATE)

    @Synchronized
    fun usedToday(now: Long = System.currentTimeMillis()): Long {
        val today = DailyUploadBudget.dayKey(now)
        if (prefs.getString("day", null) != today) {
            prefs.edit().putString("day", today).putLong("bytes", 0L).apply()
            return 0L
        }
        return prefs.getLong("bytes", 0L)
    }

    @Synchronized
    fun record(bytes: Long, now: Long = System.currentTimeMillis()) {
        if (bytes <= 0) return
        val used = usedToday(now) + bytes
        prefs.edit().putString("day", DailyUploadBudget.dayKey(now)).putLong("bytes", used).apply()
    }

    @Synchronized
    fun reset() {
        prefs.edit().putString("day", DailyUploadBudget.dayKey(System.currentTimeMillis())).putLong("bytes", 0L).apply()
    }
}
