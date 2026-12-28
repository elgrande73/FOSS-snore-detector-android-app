package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.data.ExportSummary

enum class ExportKind(val title: String, val text: String, val testTag: String) {
    EVERYTHING("Everything (.zip)", "Tables of episodes and nights, and all recordings", "export_bundle_option"),
    RECORDINGS("Recordings (.zip)", "Only the sound files", "export_audio_only_option"),
    TABLE("Table (.csv)", "All episodes with their values, for a spreadsheet", "export_csv_file_option"),
    SHARE_TABLE("Share the table", "Sends the table with another app", "quick_share_csv_option")
}

@Composable
fun ExportDialog(entries: Int, onChoose: (ExportKind) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export ${count(entries, "episode")}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (kind in ExportKind.entries) {
                    Card(
                        onClick = { onChoose(kind) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(kind.testTag)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(kind.title, fontWeight = FontWeight.Bold)
                            SettingText(kind.text)
                        }
                    }
                }
                SettingText("The files go where you choose. The app itself never sends anything.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ExportProgressDialog(text: String) {
    AlertDialog(
        onDismissRequest = { /* can't be interrupted while writing */ },
        title = { Text("Exporting") },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator()
                Text(text)
            }
        },
        confirmButton = {}
    )
}

@Composable
fun ExportSummaryDialog(summary: ExportSummary, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (summary.success) "Export finished" else "Export failed") },
        text = {
            Text(
                if (summary.success) {
                    "${count(summary.exportedAudioCount, "recording")} exported." +
                        if (summary.missingAudioCount > 0) " ${count(summary.missingAudioCount, "episode")} had none." else ""
                } else {
                    summary.errorMessage ?: "The file could not be written."
                }
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
    )
}

@Composable
fun ConfirmDeleteDialog(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("confirm_delete_button")
            ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
