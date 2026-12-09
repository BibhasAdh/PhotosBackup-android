package com.g8row.photosbackup.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.g8row.photosbackup.data.BackupSettings
import java.util.concurrent.TimeUnit

object BackupScheduler {
    private const val NOW = "backup-now"
    private const val PERIODIC = "backup-periodic"

    private fun constraints(settings: BackupSettings) = Constraints.Builder()
        .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresCharging(settings.onlyWhileCharging)
        .build()

    /** Start a pass now. Does nothing if one is already queued or running. */
    fun runNow(context: Context, settings: BackupSettings) {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(constraints(settings))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    /** Cancel the current pass. Automatic backup keeps its schedule unless turned off. */
    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NOW)
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
    }

    /** Make the periodic job match the settings. Call after any settings change. */
    fun applyAutomatic(context: Context, settings: BackupSettings) {
        val manager = WorkManager.getInstance(context)
        if (!settings.automatic) {
            manager.cancelUniqueWork(PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<BackupWorker>(30, TimeUnit.MINUTES)
            .setConstraints(constraints(settings))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        // UPDATE so a changed constraint (Wi-Fi only, charging) takes effect.
        manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun isQueuedOrRunning(context: Context): Boolean =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(NOW).get()
            .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.BLOCKED }
}
