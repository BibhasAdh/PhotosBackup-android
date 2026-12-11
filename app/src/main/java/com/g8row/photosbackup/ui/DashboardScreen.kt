package com.g8row.photosbackup.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.g8row.photosbackup.gpmc.DailyUploadBudget
import com.g8row.photosbackup.ui.theme.StatusBarIcons
import com.g8row.photosbackup.ui.theme.heroBrush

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
    val failures by vm.failures.collectAsState()
    val email by vm.email.collectAsState()
    val usedToday by vm.usedToday.collectAsState()
    var hasAccess by remember { mutableStateOf(vm.hasMediaAccess()) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasAccess = vm.hasMediaAccess()
        vm.refresh()
        if (hasAccess) vm.backUpNow()
    }

    StatusBarIcons(darkIcons = false)
    val white = Color.White
    val library = backedUp + waiting
    val working = run.done + run.failed

    // What the ring shows: this run's progress while uploading, otherwise how much
    // of the library is already in Google Photos.
    val ringProgress = when {
        run.running && run.total > 0 -> working.toFloat() / run.total
        run.running -> 0f
        hasAccess && library > 0 -> backedUp.toFloat() / library
        hasAccess -> 1f
        else -> 0f
    }
    val percent = (ringProgress * 100).toInt()

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // ── Hero ────────────────────────────────────────────────────────────
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
                .background(heroBrush())
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("PhotosBackup", style = MaterialTheme.typography.titleLarge, color = white, modifier = Modifier.weight(1f))
                email?.let {
                    Pill(
                        text = it,
                        container = white.copy(alpha = 0.18f),
                        content = white,
                        icon = Icons.Rounded.CloudDone,
                        modifier = Modifier.widthIn(max = 210.dp),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            ProgressRing(
                progress = ringProgress,
                modifier = Modifier.size(232.dp),
                strokeWidth = 16.dp,
                trackColor = white.copy(alpha = 0.2f),
                color = white,
                indeterminate = run.running && run.total == 0,
            ) {
                when {
                    run.running && run.total > 0 -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$percent%", style = MaterialTheme.typography.displayMedium, color = white)
                        Text("$working of ${run.total}", style = MaterialTheme.typography.bodyMedium, color = white.copy(alpha = 0.8f))
                    }
                    run.running -> Text("Checking…", style = MaterialTheme.typography.titleLarge, color = white)
                    !hasAccess -> Icon(Icons.Rounded.Lock, null, tint = white, modifier = Modifier.size(64.dp))
                    waiting == 0 -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = white, modifier = Modifier.size(72.dp))
                        Spacer(Modifier.height(6.dp))
                        Text("All backed up", style = MaterialTheme.typography.titleMedium, color = white)
                    }
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$percent%", style = MaterialTheme.typography.displayMedium, color = white)
                        Text("backed up", style = MaterialTheme.typography.bodyMedium, color = white.copy(alpha = 0.8f))
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                when {
                    run.running -> "Backing up"
                    !hasAccess -> "Photos access needed"
                    run.needsReconnect -> "Reconnect your account"
                    waiting == 0 -> "You're all caught up"
                    waiting == 1 -> "1 item waiting"
                    else -> "$waiting items waiting"
                },
                style = MaterialTheme.typography.headlineMedium,
                color = white,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    run.running -> run.currentName ?: "Starting…"
                    !hasAccess -> "Allow access so your photos can be backed up."
                    settings.automatic -> "Automatic backup is on" + if (settings.wifiOnly) " · Wi-Fi only" else ""
                    else -> "Automatic backup is off"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = white.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(24.dp))
            val buttonModifier = Modifier.fillMaxWidth().height(56.dp)
            val label = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            when {
                !hasAccess -> Button(
                    onClick = { permissionLauncher.launch(requiredPermissions()) },
                    modifier = buttonModifier, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = white, contentColor = Color(0xFF0B57D0)),
                ) { Text("Allow access", style = label) }

                run.needsReconnect -> Button(
                    onClick = { vm.reconnect() },
                    modifier = buttonModifier, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = white, contentColor = Color(0xFF0B57D0)),
                ) { Text("Reconnect account", style = label) }

                run.running -> OutlinedButton(
                    onClick = { vm.stop() },
                    modifier = buttonModifier, shape = CircleShape,
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, white.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = white),
                ) { Text("Stop", style = label) }

                else -> Button(
                    onClick = { vm.backUpNow() },
                    enabled = waiting > 0 || failures.isNotEmpty(),
                    modifier = buttonModifier, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = white, contentColor = Color(0xFF0B57D0),
                        disabledContainerColor = white.copy(alpha = 0.22f), disabledContentColor = white.copy(alpha = 0.7f),
                    ),
                ) { Text("Back up now", style = label) }
            }
            Spacer(Modifier.height(8.dp))
        }

        // ── Details ─────────────────────────────────────────────────────────
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            run.message?.let { message ->
                Banner(
                    icon = if (run.needsReconnect) Icons.Rounded.ErrorOutline else Icons.Rounded.Warning,
                    text = message,
                    container = if (run.needsReconnect) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
                    content = if (run.needsReconnect) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile(
                    value = backedUp.toString(), label = "Backed up", icon = Icons.Rounded.CloudDone,
                    modifier = Modifier.weight(1f),
                    tint = MaterialTheme.colorScheme.tertiary, container = MaterialTheme.colorScheme.tertiaryContainer,
                )
                StatTile(
                    value = waiting.toString(), label = "Waiting", icon = Icons.Rounded.Schedule,
                    modifier = Modifier.weight(1f),
                )
                val failed = failures.size
                StatTile(
                    value = failed.toString(), label = "Failed",
                    icon = if (failed > 0) Icons.Rounded.ErrorOutline else Icons.Rounded.Sync,
                    modifier = Modifier.weight(1f),
                    tint = if (failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    container = if (failed > 0) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }

            if (settings.dailyLimitBytes > 0) {
                val fraction = (usedToday.toFloat() / settings.dailyLimitBytes).coerceIn(0f, 1f)
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 1.dp, shadowElevation = 1.dp,
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Today's upload limit", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(
                                "${DailyUploadBudget.formatBytes(usedToday)} of ${DailyUploadBudget.label(settings.dailyLimitBytes)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                            color = if (fraction >= 1f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                        )
                    }
                }
            }

            if (!hasAccess) {
                Banner(
                    icon = Icons.Rounded.PhotoLibrary,
                    text = "Location access keeps GPS data in your uploaded originals.",
                    container = MaterialTheme.colorScheme.primaryContainer,
                    content = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
