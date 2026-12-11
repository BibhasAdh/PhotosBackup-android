package com.g8row.photosbackup.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.g8row.photosbackup.ui.theme.StatusBarIcons

private val eventPattern = Regex("""^(\d\d-\d\d) (\d\d:\d\d):\d\d \[(.+?)] (.*)$""")

private class Event(val date: String, val time: String, val tag: String, val message: String)

private fun parse(line: String): Event {
    val m = eventPattern.find(line) ?: return Event("", "", "", line)
    val (date, time, tag, message) = m.destructured
    return Event(date, time, tag, message)
}

@Composable
private fun tagColor(tag: String): Color {
    val scheme = MaterialTheme.colorScheme
    return when (tag) {
        "upload" -> scheme.error
        "backup" -> scheme.primary
        "account" -> scheme.secondary
        "albums" -> scheme.tertiary
        else -> scheme.outline
    }
}

@Composable
fun ActivityScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val failures by vm.failures.collectAsState()
    val events by vm.events.collectAsState()
    val context = LocalContext.current

    StatusBarIcons(darkIcons = !isSystemInDarkTheme())

    val parsed = events.map(::parse)

    LazyColumn(
        modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                Text("Activity", style = MaterialTheme.typography.headlineLarge)
                Text(
                    "What the app has been doing, and anything that needs a look.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            FilledTonalButton(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "PhotosBackup diagnostic report")
                        putExtra(Intent.EXTRA_TEXT, vm.diagnosticReport())
                    }
                    context.startActivity(Intent.createChooser(send, "Share diagnostic report"))
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Icon(Icons.Rounded.Share, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Share diagnostic report")
            }
        }

        if (failures.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "NEEDS ATTENTION · ${failures.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                    TextButton(onClick = { vm.clearFailures() }) { Text("Clear") }
                }
            }
            items(failures.take(50)) { failure ->
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline, null,
                            tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(22.dp),
                        )
                        Column {
                            Text(
                                failure.name, style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                failure.message, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                "RECENT EVENTS",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 2.dp),
            )
        }

        if (parsed.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Rounded.History, null,
                        tint = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.size(56.dp),
                    )
                    Text("Nothing yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Events appear here once a backup runs.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            items(parsed) { event ->
                val color = tagColor(event.tag)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.padding(top = 6.dp).size(10.dp).clip(CircleShape).background(color))
                        Box(
                            Modifier.padding(top = 4.dp).width(2.dp).weight(1f)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                    Column(Modifier.weight(1f).padding(bottom = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                event.tag.uppercase(), style = MaterialTheme.typography.labelSmall,
                                color = color, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${event.date} ${event.time}".trim(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(event.message, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
