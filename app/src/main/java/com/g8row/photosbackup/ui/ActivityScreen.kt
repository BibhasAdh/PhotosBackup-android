package com.g8row.photosbackup.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun ActivityScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val failures by vm.failures.collectAsState()
    val events by vm.events.collectAsState()
    val context = LocalContext.current

    LazyColumn(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Activity", style = MaterialTheme.typography.headlineMedium)
            Button(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "PhotosBackup diagnostic report")
                        putExtra(Intent.EXTRA_TEXT, vm.diagnosticReport())
                    }
                    context.startActivity(Intent.createChooser(send, "Share diagnostic report"))
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("Share diagnostic report") }
        }

        if (failures.isNotEmpty()) {
            item {
                Text("Failed (${failures.size})", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = { vm.clearFailures() }) { Text("Clear list") }
            }
            items(failures.take(50)) { failure ->
                Column {
                    Text(failure.name, style = MaterialTheme.typography.bodyLarge)
                    Text(failure.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        item { Text("Recent events", style = MaterialTheme.typography.titleMedium) }
        if (events.isEmpty()) {
            item { Text("Nothing yet.", style = MaterialTheme.typography.bodySmall) }
        }
        items(events) { line -> Text(line, style = MaterialTheme.typography.bodySmall) }
    }
}
