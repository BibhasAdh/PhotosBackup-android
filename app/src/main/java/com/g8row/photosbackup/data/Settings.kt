package com.g8row.photosbackup.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class MediaFilter(val title: String) {
    ALL("Photos & videos"),
    PHOTOS("Photos only"),
    VIDEOS("Videos only"),
}

data class BackupSettings(
    val automatic: Boolean = false,
    val wifiOnly: Boolean = true,
    val mediaFilter: MediaFilter = MediaFilter.ALL,
    val cutoffEnabled: Boolean = false,
    val cutoffMillis: Long = 0L,
    /** 0 means no limit. */
    val dailyLimitBytes: Long = 0L,
    val storageSaver: Boolean = false,
    val useQuota: Boolean = false,
    val concurrentUploads: Int = 2,
    val onlyWhileCharging: Boolean = false,
    /** 0 disables the battery floor. */
    val minimumBatteryPercent: Int = 0,
    val albumsFromLibrary: Boolean = false,
    /** MediaStore bucket ids to back up. Empty means every folder. */
    val selectedBuckets: Set<Long> = emptySet(),
) {
    val cutoff: Long? get() = if (cutoffEnabled) cutoffMillis else null
}

class SettingsRepository private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<BackupSettings> = _state.asStateFlow()

    @Synchronized
    fun update(transform: (BackupSettings) -> BackupSettings) {
        val next = transform(_state.value)
        _state.value = next
        save(next)
    }

    private fun load(): BackupSettings {
        val d = BackupSettings()
        return BackupSettings(
            automatic = prefs.getBoolean("automatic", d.automatic),
            wifiOnly = prefs.getBoolean("wifiOnly", d.wifiOnly),
            mediaFilter = runCatching { MediaFilter.valueOf(prefs.getString("mediaFilter", null) ?: "") }
                .getOrDefault(d.mediaFilter),
            cutoffEnabled = prefs.getBoolean("cutoffEnabled", d.cutoffEnabled),
            cutoffMillis = prefs.getLong("cutoffMillis", d.cutoffMillis),
            dailyLimitBytes = prefs.getLong("dailyLimitBytes", d.dailyLimitBytes),
            storageSaver = prefs.getBoolean("storageSaver", d.storageSaver),
            useQuota = prefs.getBoolean("useQuota", d.useQuota),
            concurrentUploads = prefs.getInt("concurrentUploads", d.concurrentUploads).coerceIn(1, 4),
            onlyWhileCharging = prefs.getBoolean("onlyWhileCharging", d.onlyWhileCharging),
            minimumBatteryPercent = prefs.getInt("minimumBatteryPercent", d.minimumBatteryPercent),
            albumsFromLibrary = prefs.getBoolean("albumsFromLibrary", d.albumsFromLibrary),
            selectedBuckets = (prefs.getStringSet("selectedBuckets", emptySet()) ?: emptySet())
                .mapNotNull { it.toLongOrNull() }.toSet(),
        )
    }

    private fun save(s: BackupSettings) {
        prefs.edit()
            .putBoolean("automatic", s.automatic)
            .putBoolean("wifiOnly", s.wifiOnly)
            .putString("mediaFilter", s.mediaFilter.name)
            .putBoolean("cutoffEnabled", s.cutoffEnabled)
            .putLong("cutoffMillis", s.cutoffMillis)
            .putLong("dailyLimitBytes", s.dailyLimitBytes)
            .putBoolean("storageSaver", s.storageSaver)
            .putBoolean("useQuota", s.useQuota)
            .putInt("concurrentUploads", s.concurrentUploads)
            .putBoolean("onlyWhileCharging", s.onlyWhileCharging)
            .putInt("minimumBatteryPercent", s.minimumBatteryPercent)
            .putBoolean("albumsFromLibrary", s.albumsFromLibrary)
            .putStringSet("selectedBuckets", s.selectedBuckets.map { it.toString() }.toSet())
            .apply()
    }

    companion object {
        @Volatile private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
