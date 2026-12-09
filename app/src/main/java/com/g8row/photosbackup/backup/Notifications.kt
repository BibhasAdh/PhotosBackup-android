package com.g8row.photosbackup.backup

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.g8row.photosbackup.MainActivity

object Notifications {
    private const val CHANNEL_PROGRESS = "backup_progress"
    private const val CHANNEL_ATTENTION = "backup_attention"
    const val PROGRESS_ID = 1001
    private const val ATTENTION_ID = 1002

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Backup progress", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ATTENTION, "Needs attention", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun progress(context: Context, done: Int, total: Int, name: String?): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Backing up to Google Photos")
            .setContentText(if (total > 0) "$done of $total" + (name?.let { " · $it" } ?: "") else "Checking your library")
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (total > 0) builder.setProgress(total, done.coerceAtMost(total), false) else builder.setProgress(0, 0, true)
        return builder.build()
    }

    private fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun updateProgress(context: Context, done: Int, total: Int, name: String?) {
        if (!canPost(context)) return
        context.getSystemService(NotificationManager::class.java)
            .notify(PROGRESS_ID, progress(context, done, total, name))
    }

    fun cancelProgress(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID)
    }

    /** A one-off message for something the user has to act on or should know about. */
    fun attention(context: Context, title: String, text: String) {
        if (!canPost(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ATTENTION)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ATTENTION_ID, notification)
    }
}
