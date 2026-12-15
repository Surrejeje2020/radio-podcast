package com.rossradio.app.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rossradio.app.BuildConfig

/** "New version available" dialog with what changed, download progress and Install. */
@Composable
fun UpdateDialog(state: UpdateState, onInstall: () -> Unit, onLater: () -> Unit) {
    val info = state.available ?: return
    if (!state.showDialog) return
    AlertDialog(
        onDismissRequest = { if (state.progress == null) onLater() },
        title = { Text("New version available") },
        text = {
            Column {
                Text(
                    "${info.name}\nYou have ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}).",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (info.notes.isNotBlank()) {
                    Text(
                        info.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                state.progress?.let { p ->
                    Text("Downloading… ${(p * 100).toInt()}%", modifier = Modifier.padding(top = 12.dp))
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
                if (state.needsPermission) {
                    Text(
                        "Allow RossRadio to install apps in the screen that just opened, then come back and tap Install again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                state.message?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp))
                }
            }
        },
        confirmButton = {
            Button(onClick = onInstall, enabled = state.progress == null) { Text("Install") }
        },
        dismissButton = {
            TextButton(onClick = onLater, enabled = state.progress == null) { Text("Later") }
        },
    )
}

/** After a crash: shows the details and lets the user copy or share them. Nothing is sent by itself. */
@Composable
fun CrashReportDialog(report: String, onDone: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("RossRadio closed unexpectedly") },
        text = {
            Column {
                Text(
                    "Last time the app stopped because of an error. Copy the details and send them to fix it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    report,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(report))
                android.widget.Toast.makeText(context, "Error details copied", android.widget.Toast.LENGTH_SHORT).show()
                onDone()
            }) { Text("Copy") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, report)
                    context.startActivity(android.content.Intent.createChooser(send, "Share error details"))
                    onDone()
                }) { Text("Share") }
                TextButton(onClick = onDone) { Text("Close") }
            }
        },
    )
}
