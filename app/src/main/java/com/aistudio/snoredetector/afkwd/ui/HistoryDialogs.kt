package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.ExportSummary
import com.aistudio.snoredetector.afkwd.data.HistoryExport
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore

/** @param text with a place for the size of the recordings, if they are a part of it */
enum class ExportKind(@param:StringRes val title: Int, @param:StringRes val text: Int, val testTag: String) {
    EVERYTHING(R.string.export_everything, R.string.export_everything_text, "export_bundle_option"),
    RECORDINGS(R.string.export_recordings, R.string.export_recordings_text, "export_audio_only_option"),
    TABLE(R.string.export_table, R.string.export_table_text, "export_csv_file_option"),
    SHARE_TABLE(R.string.share_table, R.string.share_table_text, "quick_share_csv_option")
}

@Composable
fun ExportDialog(export: HistoryExport, onChoose: (ExportKind) -> Unit, onDismiss: () -> Unit) {
    val count = export.entries.size
    val title = if (export.entries.all { it.entry is NightEntry.Snoring }) R.plurals.export_question else R.plurals.export_entries_question
    val size = remember(export) { SessionRecordingStore.formatSize(export.bytes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(title, count, count)) },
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
                            Text(stringResource(kind.title), fontWeight = FontWeight.Bold)
                            SettingText(stringResource(kind.text, size))
                        }
                    }
                }
                SettingText(stringResource(R.string.export_privacy))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun ExportProgressDialog(text: String) {
    AlertDialog(
        onDismissRequest = { /* can't be interrupted while writing */ },
        title = { Text(stringResource(R.string.exporting)) },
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
    val resources = currentResources()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (summary.success) R.string.export_finished else R.string.export_failed)) },
        text = {
            Text(
                if (summary.success) {
                    listOfNotNull(
                        resources.count(R.plurals.exported_recordings, summary.exportedAudioCount),
                        if (summary.missingAudioCount > 0) resources.count(R.plurals.episodes_without_recording, summary.missingAudioCount) else null
                    ).joinToString(" ")
                } else {
                    summary.errorMessage ?: stringResource(R.string.file_not_written)
                }
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } }
    )
}

@Composable
fun ConfirmDeleteDialog(title: String, text: String, button: String = stringResource(R.string.delete), onConfirm: () -> Unit, onDismiss: () -> Unit) {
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
            ) { Text(button) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}
