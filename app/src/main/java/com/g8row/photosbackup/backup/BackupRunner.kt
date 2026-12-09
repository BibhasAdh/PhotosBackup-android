package com.g8row.photosbackup.backup

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.g8row.photosbackup.data.AccountStore
import com.g8row.photosbackup.data.AlbumRegistry
import com.g8row.photosbackup.data.BackupDatabase
import com.g8row.photosbackup.data.BackupSettings
import com.g8row.photosbackup.data.DailyUploadTracker
import com.g8row.photosbackup.data.EventLog
import com.g8row.photosbackup.data.SettingsRepository
import com.g8row.photosbackup.gpmc.DailyUploadBudget
import com.g8row.photosbackup.gpmc.ErrorKind
import com.g8row.photosbackup.gpmc.GPMCClient
import com.g8row.photosbackup.gpmc.GPMCError
import com.g8row.photosbackup.gpmc.UploadOutcome
import com.g8row.photosbackup.media.MediaItem
import com.g8row.photosbackup.media.MediaScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.atomic.AtomicReference

sealed interface RunOutcome {
    /** Everything pending was handled (individual items may have failed). */
    object Completed : RunOutcome
    /** Stopped before finishing. [retryLater] says whether trying again unattended can help. */
    data class Stopped(val reason: String, val retryLater: Boolean, val needsReconnect: Boolean = false) : RunOutcome
    object NotConnected : RunOutcome
}

/**
 * One backup pass: scan, then upload every new or changed item. The Android
 * counterpart of the iOS AutomaticBackupCoordinator + UploadQueue, minus the
 * parts that only existed to survive iOS background limits.
 */
class BackupRunner(private val context: Context) {
    private val db = BackupDatabase.get(context)
    private val settingsRepo = SettingsRepository.get(context)
    private val tracker = DailyUploadTracker(context)

    suspend fun run(): RunOutcome {
        val settings = settingsRepo.state.value
        val authData = AccountStore(context).authData() ?: return RunOutcome.NotConnected
        val client = try {
            GPMCClient(authData)
        } catch (e: GPMCError) {
            return stopped(RunOutcome.Stopped(e.message.orEmpty(), retryLater = false, needsReconnect = true))
        }

        batteryPause(settings)?.let { return stopped(RunOutcome.Stopped(it, retryLater = true)) }
        budgetPause(settings)?.let { return stopped(RunOutcome.Stopped(it, retryLater = false)) }

        val items = MediaScanner.pending(context, settings, db.loadDone())
        EventLog.record("backup", "Run started with ${items.size} item(s) to check")
        BackupState.begin(items.size)
        if (items.isEmpty()) {
            BackupState.finish(null)
            return RunOutcome.Completed
        }

        val stop = AtomicReference<RunOutcome.Stopped?>(null)
        val mirror = HashMap<String, MutableList<String>>()
        val gate = Semaphore(settings.concurrentUploads.coerceIn(1, 4))

        try {
            coroutineScope {
                for (item in items) {
                    if (stop.get() != null) break
                    gate.acquire()
                    // Re-check the policies as late as possible, once a slot is free.
                    val pause = batteryPause(settings)?.let { RunOutcome.Stopped(it, retryLater = true) }
                        ?: budgetPause(settings)?.let { RunOutcome.Stopped(it, retryLater = false) }
                    if (stop.get() != null || pause != null) {
                        if (pause != null) stop.compareAndSet(null, pause)
                        gate.release()
                        break
                    }
                    launch {
                        try {
                            processOne(client, item, settings, mirror, stop)
                        } finally {
                            gate.release()
                        }
                    }
                }
            }
        } finally {
            if (settings.albumsFromLibrary) mirrorAlbums(client, settings, mirror)
        }

        stop.get()?.let { return stopped(it) }
        val state = BackupState.state.value
        EventLog.record("backup", "Run finished: ${state.done} backed up, ${state.failed} failed")
        BackupState.finish(
            if (state.failed > 0) "${state.failed} item(s) failed. See Activity for details." else null,
        )
        return RunOutcome.Completed
    }

    private fun stopped(outcome: RunOutcome.Stopped): RunOutcome {
        EventLog.record("backup", "Stopped: ${outcome.reason}")
        BackupState.finish(outcome.reason, outcome.needsReconnect)
        return outcome
    }

    private suspend fun processOne(
        client: GPMCClient,
        item: MediaItem,
        settings: BackupSettings,
        mirror: MutableMap<String, MutableList<String>>,
        stop: AtomicReference<RunOutcome.Stopped?>,
    ) {
        BackupState.update { it.copy(currentName = item.name) }
        try {
            val outcome = uploadWithRetry(client, item, settings)
            val uploaded = outcome is UploadOutcome.Uploaded
            db.markDone(item.id, item.modifiedSeconds, outcome.mediaKey, item.size, uploaded)
            if (uploaded) tracker.record(item.size)
            if (settings.albumsFromLibrary) {
                synchronized(mirror) { mirror.getOrPut(item.bucketName) { mutableListOf() }.add(outcome.mediaKey) }
            }
            BackupState.update {
                it.copy(done = it.done + 1, alreadyBackedUp = it.alreadyBackedUp + if (uploaded) 0 else 1)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GPMCError) {
            when (e.kind) {
                ErrorKind.CredentialRejected, ErrorKind.TokenBound ->
                    stop.compareAndSet(
                        null,
                        RunOutcome.Stopped(
                            "Google rejected the stored credential. Connect the account again.",
                            retryLater = false,
                            needsReconnect = true,
                        ),
                    )
                ErrorKind.StorageFull ->
                    stop.compareAndSet(
                        null,
                        RunOutcome.Stopped("The Google account is out of storage. Free up space in Google Photos, then resume.", retryLater = false),
                    )
                else -> fail(item, e.message.orEmpty())
            }
        } catch (e: Exception) {
            fail(item, e.message ?: e.javaClass.simpleName)
        }
        Notifications.updateProgress(
            context, BackupState.state.value.done + BackupState.state.value.failed,
            BackupState.state.value.total, item.name,
        )
    }

    private fun fail(item: MediaItem, message: String) {
        db.recordFailure(item.id, item.name, message)
        EventLog.record("upload", "${item.name} failed: $message")
        BackupState.update { it.copy(failed = it.failed + 1) }
    }

    /** Temporary failures retry with a growing pause, like the iOS queue's retry rule. */
    private suspend fun uploadWithRetry(client: GPMCClient, item: MediaItem, settings: BackupSettings): UploadOutcome {
        var attempt = 0
        while (true) {
            try {
                return client.upload(
                    source = MediaScanner.source(context, item),
                    filename = item.name,
                    modifiedSeconds = item.timestampSeconds,
                    useQuota = settings.useQuota,
                    saver = settings.storageSaver,
                )
            } catch (e: GPMCError) {
                attempt++
                if (!e.isRetryable || attempt >= MAX_ATTEMPTS) throw e
                EventLog.record("upload", "${item.name} will retry (attempt $attempt): ${e.message}")
                delay(2_000L * (1L shl (attempt - 1)))
            }
        }
    }

    /** Groups uploaded items into Google Photos albums named after their device folder. */
    private suspend fun mirrorAlbums(client: GPMCClient, settings: BackupSettings, mirror: Map<String, List<String>>) {
        val registry = AlbumRegistry(context)
        val model = GPMCClient.commitProfile(settings.useQuota, settings.storageSaver).model
        for ((name, keys) in mirror) {
            try {
                for (chunk in keys.chunked(ALBUM_BATCH)) {
                    val existing = registry.key(name)
                    if (existing == null) {
                        registry.put(name, client.createAlbum(name, chunk, model))
                    } else {
                        client.addMediaToAlbum(existing, chunk, model)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EventLog.record("albums", "Could not add to album \"$name\": ${e.message}")
            }
        }
    }

    private fun batteryPause(settings: BackupSettings): String? {
        val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (settings.onlyWhileCharging && !charging) return "Waiting for the charger."
        if (settings.minimumBatteryPercent > 0 && level >= 0 && !charging) {
            val percent = level * 100 / scale
            if (percent < settings.minimumBatteryPercent) {
                return "Battery is at $percent%, below your ${settings.minimumBatteryPercent}% minimum."
            }
        }
        return null
    }

    private fun budgetPause(settings: BackupSettings): String? =
        DailyUploadBudget.decision(settings.dailyLimitBytes, tracker.usedToday()).pauseReason

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val ALBUM_BATCH = 100
    }
}
