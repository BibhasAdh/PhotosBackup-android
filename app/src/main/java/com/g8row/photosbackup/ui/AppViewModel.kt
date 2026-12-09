package com.g8row.photosbackup.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.g8row.photosbackup.BuildConfig
import com.g8row.photosbackup.backup.BackupScheduler
import com.g8row.photosbackup.backup.BackupState
import com.g8row.photosbackup.data.AccountStore
import com.g8row.photosbackup.data.AlbumRegistry
import com.g8row.photosbackup.data.BackupDatabase
import com.g8row.photosbackup.data.BackupSettings
import com.g8row.photosbackup.data.DailyUploadTracker
import com.g8row.photosbackup.data.EventLog
import com.g8row.photosbackup.data.FailureRecord
import com.g8row.photosbackup.data.SettingsRepository
import com.g8row.photosbackup.gpmc.DailyUploadBudget
import com.g8row.photosbackup.gpmc.GPMCClient
import com.g8row.photosbackup.gpmc.TokenExchange
import com.g8row.photosbackup.media.MediaFolder
import com.g8row.photosbackup.media.MediaScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(private val app: Application) : AndroidViewModel(app) {
    private val settingsRepo = SettingsRepository.get(app)
    private val account = AccountStore(app)
    private val db = BackupDatabase.get(app)

    val settings: StateFlow<BackupSettings> = settingsRepo.state
    val run = BackupState.state

    val connected = MutableStateFlow(account.isConnected())
    val email = MutableStateFlow(account.email())
    /** Progress or failure text for the sign-in flow. */
    val connectMessage = MutableStateFlow<String?>(null)
    val connecting = MutableStateFlow(false)

    val backedUp = MutableStateFlow(0)
    val waiting = MutableStateFlow(0)
    val failures = MutableStateFlow<List<FailureRecord>>(emptyList())
    val events = MutableStateFlow<List<String>>(emptyList())
    val folders = MutableStateFlow<List<MediaFolder>>(emptyList())
    val usedToday = MutableStateFlow(0L)

    fun hasMediaAccess(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED
    }

    /** Recount what is backed up and what is waiting. Cheap enough to call on resume. */
    fun refresh() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                backedUp.value = db.doneCount()
                failures.value = db.failures()
                events.value = EventLog.recent()
                usedToday.value = DailyUploadTracker(app).usedToday()
                waiting.value = if (hasMediaAccess()) {
                    try {
                        MediaScanner.pending(app, settings.value, db.loadDone()).size
                    } catch (_: SecurityException) {
                        0
                    }
                } else 0
            }
        }
    }

    fun loadFolders() {
        if (!hasMediaAccess()) return
        viewModelScope.launch {
            folders.value = withContext(Dispatchers.IO) { MediaScanner.folders(app) }
        }
    }

    fun updateSettings(transform: (BackupSettings) -> BackupSettings) {
        settingsRepo.update(transform)
        BackupScheduler.applyAutomatic(app, settings.value)
        refresh()
    }

    /** Called with the `oauth_token` cookie captured by the sign-in web view. */
    fun onTokenCaptured(token: String) {
        if (connecting.value) return
        connecting.value = true
        connectMessage.value = "Signing in…"
        viewModelScope.launch {
            try {
                val result = TokenExchange.run(token)
                if (result.email == "unknown") {
                    EventLog.record("account", "Google did not return the account email")
                }
                connectMessage.value = "Checking access…"
                GPMCClient(result.authData).validateReadAccess()
                account.save(result.authData, result.email)
                email.value = result.email
                connected.value = true
                connectMessage.value = null
                EventLog.record("account", "Signed in and verified read access")
            } catch (e: TokenExchange.Failure) {
                connectMessage.value = e.message
                EventLog.record("account", "Sign-in failed: ${e.message}")
            } catch (e: Exception) {
                connectMessage.value = e.message ?: "Sign-in failed."
                EventLog.record("account", "Sign-in failed: ${e.message}")
            } finally {
                connecting.value = false
            }
        }
    }

    fun clearConnectMessage() {
        connectMessage.value = null
    }

    fun disconnect() {
        BackupScheduler.stop(app)
        account.clear()
        AlbumRegistry(app).clear()
        db.forgetAll()
        connected.value = false
        email.value = null
        EventLog.record("account", "Disconnected")
        refresh()
    }

    /** Drops only the credential. The record of what is backed up stays, so nothing is re-uploaded. */
    fun reconnect() {
        BackupScheduler.stop(app)
        account.clear()
        connected.value = false
        email.value = null
        BackupState.finish(null)
        EventLog.record("account", "Credential cleared for reconnect")
    }

    fun backUpNow() {
        BackupScheduler.runNow(app, settings.value)
    }

    fun stop() {
        BackupScheduler.stop(app)
        // Re-arm the periodic job if automatic backup is on; only this pass stops.
        BackupScheduler.applyAutomatic(app, settings.value)
        BackupState.finish("Stopped by you")
    }

    fun clearFailures() {
        db.clearFailures()
        refresh()
    }

    fun recheckEverything() {
        db.forgetAll()
        refresh()
    }

    fun resetDailyCounter() {
        DailyUploadTracker(app).reset()
        refresh()
    }

    /** Plain-text report for sharing. Contains no tokens and no account email. */
    fun diagnosticReport(): String {
        val s = settings.value
        val r = run.value
        return buildString {
            appendLine("PhotosBackup for Android ${BuildConfig.VERSION_NAME}")
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine()
            appendLine("connected: ${connected.value}")
            appendLine("backed up: ${backedUp.value}, waiting: ${waiting.value}, failed: ${failures.value.size}")
            appendLine("run: running=${r.running} done=${r.done}/${r.total} failed=${r.failed} message=${r.message}")
            appendLine()
            appendLine("automatic=${s.automatic} wifiOnly=${s.wifiOnly} filter=${s.mediaFilter} cutoff=${s.cutoff}")
            appendLine("dailyLimit=${DailyUploadBudget.label(s.dailyLimitBytes)} usedToday=${DailyUploadBudget.formatBytes(usedToday.value)}")
            appendLine("storageSaver=${s.storageSaver} useQuota=${s.useQuota} concurrent=${s.concurrentUploads}")
            appendLine("charging=${s.onlyWhileCharging} minBattery=${s.minimumBatteryPercent} albums=${s.albumsFromLibrary} folders=${s.selectedBuckets.size}")
            appendLine()
            appendLine("failures:")
            failures.value.take(50).forEach { appendLine("- ${it.name}: ${it.message}") }
            appendLine()
            appendLine("events (newest first):")
            EventLog.recent(150).forEach { appendLine(it) }
        }
    }
}
