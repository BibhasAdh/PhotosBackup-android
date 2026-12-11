package com.g8row.photosbackup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoAlbum
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import com.g8row.photosbackup.ui.theme.StatusBarIcons
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private fun MediaFilter.short(): String = when (this) {
    MediaFilter.ALL -> "All"
    MediaFilter.PHOTOS -> "Photos"
    MediaFilter.VIDEOS -> "Videos"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val s by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val email by vm.email.collectAsState()
    var showDate by remember { mutableStateOf(false) }
    var showFolders by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmRecheck by remember { mutableStateOf(false) }

    StatusBarIcons(darkIcons = !androidx.compose.foundation.isSystemInDarkTheme())
    LaunchedEffect(Unit) { vm.loadFolders() }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
            Text("Settings", style = MaterialTheme.typography.headlineLarge)
            Text(
                "Choose what gets backed up, and when.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        GroupCard("Automatic backup") {
            SwitchRow(
                Icons.Rounded.Autorenew, "Back up automatically",
                "Checks for new photos about every 30 minutes", s.automatic,
            ) { on -> vm.updateSettings { it.copy(automatic = on) } }
            SwitchRow(
                Icons.Rounded.Wifi, "Wi-Fi only", "Wait for an unmetered connection", s.wifiOnly,
            ) { on -> vm.updateSettings { it.copy(wifiOnly = on) } }
            SwitchRow(
                Icons.Rounded.BatteryChargingFull, "Only while charging", null, s.onlyWhileCharging,
            ) { on -> vm.updateSettings { it.copy(onlyWhileCharging = on) } }
            SliderRow(
                icon = Icons.Rounded.BatteryAlert,
                title = "Minimum battery",
                valueLabel = if (s.minimumBatteryPercent == 0) "Off" else "${s.minimumBatteryPercent}%",
                value = s.minimumBatteryPercent / 5f,
                range = 0f..10f,
                steps = 9,
            ) { v -> vm.updateSettings { it.copy(minimumBatteryPercent = v.roundToInt() * 5) } }
        }

        GroupCard("What to back up") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                MediaFilter.values().forEachIndexed { index, filter ->
                    SegmentedButton(
                        selected = s.mediaFilter == filter,
                        onClick = { vm.updateSettings { it.copy(mediaFilter = filter) } },
                        shape = SegmentedButtonDefaults.itemShape(index, MediaFilter.values().size),
                    ) { Text(filter.short()) }
                }
            }
            ClickRow(
                Icons.Rounded.Folder, "Folders",
                if (s.selectedBuckets.isEmpty()) "Every folder" else "${s.selectedBuckets.size} selected",
            ) { vm.loadFolders(); showFolders = true }
            SwitchRow(
                Icons.Rounded.CalendarMonth, "Only back up from a date", null, s.cutoffEnabled,
            ) { on ->
                vm.updateSettings {
                    it.copy(
                        cutoffEnabled = on,
                        cutoffMillis = if (it.cutoffMillis == 0L) System.currentTimeMillis() else it.cutoffMillis,
                    )
                }
            }
            if (s.cutoffEnabled) {
                ClickRow(
                    Icons.Rounded.Event, "Start date",
                    DateFormat.getDateInstance(DateFormat.LONG).format(Date(s.cutoffMillis)),
                ) { showDate = true }
            }
            SwitchRow(
                Icons.Rounded.PhotoAlbum, "Create Google Photos albums",
                "Group uploads into albums named after their folder", s.albumsFromLibrary,
            ) { on -> vm.updateSettings { it.copy(albumsFromLibrary = on) } }
        }

        GroupCard("Upload limits") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconBadge(Icons.Rounded.Timer)
                    Column {
                        Text("Daily upload limit", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Pauses for the day once reached",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DailyUploadBudget.limitChoices.forEach { limit ->
                        FilterChip(
                            selected = s.dailyLimitBytes == limit,
                            onClick = { vm.updateSettings { it.copy(dailyLimitBytes = limit) } },
                            label = { Text(DailyUploadBudget.label(limit)) },
                        )
                    }
                }
            }
            SliderRow(
                icon = Icons.Rounded.Speed,
                title = "Simultaneous uploads",
                valueLabel = s.concurrentUploads.toString(),
                value = s.concurrentUploads.toFloat(),
                range = 1f..4f,
                steps = 2,
            ) { v -> vm.updateSettings { it.copy(concurrentUploads = v.roundToInt().coerceIn(1, 4)) } }
        }

        GroupCard("Storage") {
            SwitchRow(
                Icons.Rounded.Compress, "Storage saver",
                "Ask Google to recompress uploads instead of keeping originals", s.storageSaver,
            ) { on -> vm.updateSettings { it.copy(storageSaver = on) } }
            SwitchRow(
                Icons.Rounded.Storage, "Count against storage quota",
                "Off uploads as a device whose uploads don't count against your storage", s.useQuota,
            ) { on -> vm.updateSettings { it.copy(useQuota = on) } }
        }

        GroupCard("Account") {
            email?.let {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    IconBadge(Icons.Rounded.Person)
                    Column {
                        Text(it, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Connected",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
            ClickRow(
                Icons.Rounded.Refresh, "Re-check whole library",
                "Compare every photo against Google again",
            ) { confirmRecheck = true }
            ClickRow(
                Icons.AutoMirrored.Rounded.Logout, "Disconnect account", danger = true,
            ) { confirmDisconnect = true }
        }
        Spacer(Modifier.height(8.dp))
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
                    Text(
                        "Leave all unchecked to back up every folder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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

    if (confirmRecheck) {
        AlertDialog(
            onDismissRequest = { confirmRecheck = false },
            title = { Text("Re-check whole library?") },
            text = { Text("Every photo is compared against Google again. Nothing is uploaded twice, but it can take a while on a large library.") },
            confirmButton = {
                TextButton(onClick = { confirmRecheck = false; vm.recheckEverything() }) { Text("Re-check") }
            },
            dismissButton = { TextButton(onClick = { confirmRecheck = false }) { Text("Cancel") } },
        )
    }

    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Disconnect account?") },
            text = { Text("Backed-up photos stay in Google Photos. This device will forget which ones were uploaded.") },
            confirmButton = {
                TextButton(onClick = { confirmDisconnect = false; vm.disconnect() }) {
                    Text("Disconnect", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } },
        )
    }
}
