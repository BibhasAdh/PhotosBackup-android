package com.g8row.photosbackup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.g8row.photosbackup.data.MediaFilter
import com.g8row.photosbackup.gpmc.DailyUploadBudget
import java.text.DateFormat
import java.util.Date

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun SwitchRow(title: String, detail: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val s by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val email by vm.email.collectAsState()
    var showDate by remember { mutableStateOf(false) }
    var showFolders by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.loadFolders() }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        Section("Automatic backup")
        SwitchRow("Back up automatically", "Checks for new photos about every 30 minutes", s.automatic) { on ->
            vm.updateSettings { it.copy(automatic = on) }
        }
        SwitchRow("Wi-Fi only", "Wait for an unmetered connection", s.wifiOnly) { on ->
            vm.updateSettings { it.copy(wifiOnly = on) }
        }
        SwitchRow("Only while charging", null, s.onlyWhileCharging) { on ->
            vm.updateSettings { it.copy(onlyWhileCharging = on) }
        }
        Text(
            if (s.minimumBatteryPercent == 0) "Minimum battery: off" else "Minimum battery: ${s.minimumBatteryPercent}%",
        )
        Slider(
            value = s.minimumBatteryPercent / 5f,
            onValueChange = { v -> vm.updateSettings { it.copy(minimumBatteryPercent = v.toInt() * 5) } },
            valueRange = 0f..10f,
            steps = 9,
        )

        HorizontalDivider()
        Section("What to back up")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MediaFilter.values().forEach { filter ->
                FilterChip(
                    selected = s.mediaFilter == filter,
                    onClick = { vm.updateSettings { it.copy(mediaFilter = filter) } },
                    label = { Text(filter.title) },
                )
            }
        }
        OutlinedButton(onClick = { vm.loadFolders(); showFolders = true }, modifier = Modifier.fillMaxWidth()) {
            Text(if (s.selectedBuckets.isEmpty()) "Folders: all" else "Folders: ${s.selectedBuckets.size} selected")
        }
        SwitchRow("Only back up from a date", null, s.cutoffEnabled) { on ->
            vm.updateSettings {
                it.copy(cutoffEnabled = on, cutoffMillis = if (it.cutoffMillis == 0L) System.currentTimeMillis() else it.cutoffMillis)
            }
        }
        if (s.cutoffEnabled) {
            OutlinedButton(onClick = { showDate = true }, modifier = Modifier.fillMaxWidth()) {
                Text("From " + DateFormat.getDateInstance().format(Date(s.cutoffMillis)))
            }
        }
        SwitchRow("Create Google Photos albums", "Group uploads into albums named after their folder", s.albumsFromLibrary) { on ->
            vm.updateSettings { it.copy(albumsFromLibrary = on) }
        }

        HorizontalDivider()
        Section("Upload limits")
        Text("Daily upload limit")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DailyUploadBudget.limitChoices.take(3).forEach { limit ->
                FilterChip(
                    selected = s.dailyLimitBytes == limit,
                    onClick = { vm.updateSettings { it.copy(dailyLimitBytes = limit) } },
                    label = { Text(DailyUploadBudget.label(limit)) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DailyUploadBudget.limitChoices.drop(3).forEach { limit ->
                FilterChip(
                    selected = s.dailyLimitBytes == limit,
                    onClick = { vm.updateSettings { it.copy(dailyLimitBytes = limit) } },
                    label = { Text(DailyUploadBudget.label(limit)) },
                )
            }
        }
        Text("Simultaneous uploads: ${s.concurrentUploads}")
        Slider(
            value = s.concurrentUploads.toFloat(),
            onValueChange = { v -> vm.updateSettings { it.copy(concurrentUploads = v.toInt().coerceIn(1, 4)) } },
            valueRange = 1f..4f,
            steps = 2,
        )

        HorizontalDivider()
        Section("Storage")
        SwitchRow("Storage saver", "Ask Google to recompress uploads instead of keeping originals", s.storageSaver) { on ->
            vm.updateSettings { it.copy(storageSaver = on) }
        }
        SwitchRow("Count against storage quota", "Off uploads as a device whose uploads do not count against your storage", s.useQuota) { on ->
            vm.updateSettings { it.copy(useQuota = on) }
        }

        HorizontalDivider()
        Section("Account")
        email?.let { Text("Signed in as $it") }
        OutlinedButton(onClick = { vm.recheckEverything() }, modifier = Modifier.fillMaxWidth()) {
            Text("Re-check whole library against Google")
        }
        OutlinedButton(onClick = { confirmDisconnect = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Disconnect account")
        }
    }

    if (showDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = s.cutoffMillis.takeIf { it > 0 })
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis -> vm.updateSettings { it.copy(cutoffMillis = millis) } }
                    showDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }

    if (showFolders) {
        AlertDialog(
            onDismissRequest = { showFolders = false },
            title = { Text("Folders to back up") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Leave all unchecked to back up every folder.", style = MaterialTheme.typography.bodySmall)
                    folders.forEach { folder ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = folder.id in s.selectedBuckets,
                                onCheckedChange = { on ->
                                    vm.updateSettings {
                                        it.copy(selectedBuckets = if (on) it.selectedBuckets + folder.id else it.selectedBuckets - folder.id)
                                    }
                                },
                            )
                            Text("${folder.name} (${folder.count})")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFolders = false }) { Text("Done") } },
        )
    }

    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Disconnect account?") },
            text = { Text("Backed-up photos stay in Google Photos. This device will forget which ones were uploaded.") },
            confirmButton = {
                TextButton(onClick = { confirmDisconnect = false; vm.disconnect() }) { Text("Disconnect") }
            },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } },
        )
    }
}
