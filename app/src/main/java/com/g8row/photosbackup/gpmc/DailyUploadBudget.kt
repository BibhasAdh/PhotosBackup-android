package com.g8row.photosbackup.gpmc

import java.time.ZoneId
import java.util.Locale

/** Pure policy and formatting helpers for the daily upload data limit. */
object DailyUploadBudget {
    class Decision(val allowsUploads: Boolean, val pauseReason: String?)

    /** Choices shown in Settings (0 disables the limit). Decimal SI bytes. */
    val limitChoices: List<Long> = listOf(
        0L, 500_000_000L, 1_000_000_000L, 2_000_000_000L, 5_000_000_000L, 10_000_000_000L,
    )

    fun formatBytes(bytes: Long): String {
        val b = maxOf(0L, bytes)
        return if (b >= 1_000_000_000L) {
            val gb = b / 1_000_000_000.0
            if (gb == Math.floor(gb)) "${gb.toLong()} GB" else String.format(Locale.US, "%.1f GB", gb)
        } else {
            "${b / 1_000_000} MB"
        }
    }

    fun label(limitBytes: Long): String = if (limitBytes <= 0) "Off" else formatBytes(limitBytes)

    /** Local calendar day identifier (`yyyy-MM-dd`) for resetting the daily counter. */
    fun dayKey(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toString()

    fun decision(limitBytes: Long, usedTodayBytes: Long): Decision {
        if (limitBytes <= 0 || usedTodayBytes < limitBytes) return Decision(true, null)
        return Decision(false, "Daily upload limit reached (${formatBytes(limitBytes)}). Resumes tomorrow.")
    }
}
