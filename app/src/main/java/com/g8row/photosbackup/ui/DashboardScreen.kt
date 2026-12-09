package com.g8row.photosbackup.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.g8row.photosbackup.gpmc.DailyUploadBudget

private fun requiredPermissions(): Array<String> {
    val list = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= 33) {
        list += Manifest.permission.READ_MEDIA_IMAGES
        list += Manifest.permission.READ_MEDIA_VIDEO
        list += Manifest.permission.POST_NOTIFICATIONS
    } else {
        list += Manifest.permission.READ_EXTERNAL_STORAGE
    }
    if (Build.VERSION.SDK_INT >= 29) list += Manifest.permission.ACCESS_MEDIA_LOCATION
    return list.toTypedArray()
}

@Composable
fun DashboardScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val run by vm.run.collectAsState()
    val settings by vm.settings.collectAsState()
    val backedUp by vm.backedUp.collectAsState()
    val waiting by vm.waiting.collectAsState()
    val email by vm.email.collectAsState()
    val usedToday by vm.usedToday.collectAsState()
    var hasAccess by remember { mutableStateOf(vm.hasMediaAccess()) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasAccess = vm.hasMediaAccess()
        vm.refresh()
        if (hasAccess) vm.backUpNow()
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Backup", style = MaterialTheme.typography.headlineMedium)
        email?.let { Text("Signed in as $it", style = MaterialTheme.typography.bodyMedium) }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        run.running -> "Backing up"
                        waiting == 0 && hasAccess -> "Everything is backed up"
                        else -> "$waiting waiting to back up"
                    },
                    style = MaterialTheme.typography.titleLarge,
                )
                if (run.running) {
                    if (run.total > 0) {
                        LinearProgressIndicator(
                            progress = { (run.done + run.failed).toFloat() / run.total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("${run.done + run.failed} of ${run.total}")
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    run.currentName?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text("$backedUp backed up")
                    if (run.failed > 0) Text("${run.failed} failed", color = MaterialTheme.colorScheme.error)
                }
                if (settings.dailyLimitBytes > 0) {
                    Text(
                        "Today: ${DailyUploadBudget.formatBytes(usedToday)} of ${DailyUploadBudget.label(settings.dailyLimitBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                run.message?.let {
                    Text(
                        it,
                        color = if (run.needsReconnect) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!hasAccess) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Photos access needed", style = MaterialTheme.typography.titleMedium)
                    Text("Allow access to your photos and videos so they can be backed up. Location access keeps GPS data in the uploaded originals.")
                    Button(onClick = { permissionLauncher.launch(requiredPermissions()) }) { Text("Allow access") }
                }
            }
        } else if (run.needsReconnect) {
            Button(onClick = { vm.reconnect() }, modifier = Modifier.fillMaxWidth()) { Text("Reconnect account") }
        } else if (run.running) {
            OutlinedButton(onClick = { vm.stop() }, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
        } else {
            Button(
                onClick = { vm.backUpNow() },
                enabled = waiting > 0 || run.failed > 0,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Back up now") }
        }

        if (settings.automatic) {
            Text(
                "Automatic backup is on. New photos are checked about every 30 minutes" +
                    if (settings.wifiOnly) " while on Wi-Fi." else ".",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
