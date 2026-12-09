package com.g8row.photosbackup.backup

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.g8row.photosbackup.data.EventLog

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = Notifications.progress(applicationContext, 0, 0, null)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(Notifications.PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(Notifications.PROGRESS_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        // Android 12+ refuses to start a foreground service from the background.
        // The run still works as ordinary (but killable) background work.
        try {
            setForeground(getForegroundInfo())
        } catch (e: Exception) {
            EventLog.record("backup", "Could not run in the foreground: ${e.message}")
        }
        try {
            return when (val outcome = BackupRunner(applicationContext).run()) {
                RunOutcome.Completed -> Result.success()
                RunOutcome.NotConnected -> Result.failure()
                is RunOutcome.Stopped -> {
                    if (outcome.needsReconnect) {
                        Notifications.attention(applicationContext, "Reconnect your Google account", outcome.reason)
                    }
                    if (outcome.retryLater) Result.retry() else Result.success()
                }
            }
        } finally {
            BackupState.update { it.copy(running = false, currentName = null) }
            Notifications.cancelProgress(applicationContext)
        }
    }
}
