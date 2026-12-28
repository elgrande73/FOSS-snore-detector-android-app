package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.DateFormat
import java.util.Date

/**
 * Settings card for the opt-in full-session recording: the switch, its storage cost and the
 * recordings kept on the device.
 */
@Composable
fun SessionRecordingCard(viewModel: SnoreViewModel) {
    val enabled by viewModel.recordFullSession.collectAsState()
    val recordings by viewModel.sessionRecordings.collectAsState()
    val freeBytes by viewModel.sessionStorageFreeBytes.collectAsState()
    val isMonitoring by SnoreDetectionService.isServiceRunning.collectAsState()
    val exportProgress by viewModel.exportProgressText.collectAsState()

    val context = LocalContext.current
    var pendingExportPath by rememberSaveable { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri ->
        val path = pendingExportPath
        if (uri != null && path != null) {
            viewModel.exportSingleAudio(path, uri) { success ->
                val message = if (success) R.string.recording_saved else R.string.recording_not_saved
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
        pendingExportPath = null
    }

    LaunchedEffect(isMonitoring) {
        viewModel.refreshSessionRecordings()
    }

    SessionRecordingCardContent(
        enabled = enabled,
        isMonitoring = isMonitoring,
        recordings = recordings,
        freeBytes = freeBytes,
        exportProgress = exportProgress,
        onEnabledChange = viewModel::updateRecordFullSession,
        onSave = { recording ->
            pendingExportPath = recording.file.absolutePath
            exportLauncher.launch(recording.exportFileName)
        },
        onDelete = viewModel::deleteSessionRecording
    )
}

@Composable
fun SessionRecordingCardContent(
    enabled: Boolean,
    isMonitoring: Boolean,
    recordings: List<SessionRecording>,
    freeBytes: Long,
    exportProgress: String?,
    onEnabledChange: (Boolean) -> Unit,
    onSave: (SessionRecording) -> Unit,
    onDelete: (SessionRecording) -> Unit
) {
    var pendingDelete by remember { mutableStateOf<SessionRecording?>(null) }

    SettingCard("session_recording_card") {
        SwitchRow(
            title = stringResource(R.string.record_nights),
            text = stringResource(R.string.record_nights_text),
            checked = enabled,
            onCheckedChange = onEnabledChange,
            testTag = "record_full_session_switch",
            enabled = !isMonitoring
        )
        Text(
            text = storageSummary(currentResources(), freeBytes),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("session_storage_summary")
        )
        if (isMonitoring) {
            Text(
                text = stringResource(R.string.record_nights_locked),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }

        recordings.forEach { recording ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SessionRecordingRow(
                recording = recording,
                actionsEnabled = !isMonitoring && exportProgress == null,
                onSave = { onSave(recording) },
                onDelete = { pendingDelete = recording }
            )
        }

        if (exportProgress != null) {
            Text(
                text = exportProgress,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }

    pendingDelete?.let { recording ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = {
                Text(
                    text = stringResource(R.string.delete_recording_question),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.delete_recording_text, formatStartTime(recording), SessionRecordingStore.formatSize(recording.sizeBytes)),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(recording)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_session_recording")
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun SessionRecordingRow(
    recording: SessionRecording,
    actionsEnabled: Boolean,
    onSave: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatStartTime(recording),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.length_and_size, formatDuration(recording.durationSeconds.toDouble()), SessionRecordingStore.formatSize(recording.sizeBytes)),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(
            onClick = onSave,
            enabled = actionsEnabled,
            modifier = Modifier.testTag("save_session_recording_${recording.startTimeMillis}")
        ) {
            Text(stringResource(R.string.save))
        }
        TextButton(
            onClick = onDelete,
            enabled = actionsEnabled,
            modifier = Modifier.testTag("delete_session_recording_${recording.startTimeMillis}")
        ) {
            Text(stringResource(R.string.delete))
        }
    }
}

internal fun storageSummary(resources: Resources, freeBytes: Long): String {
    fun size(hours: Int) = SessionRecordingStore.formatSize(hours * SessionRecordingStore.BYTES_PER_HOUR)
    return resources.getString(
        R.string.record_nights_storage, size(1), size(8), size(12), SessionRecordingStore.formatSize(freeBytes),
        SessionRecordingStore.formatSize(SessionRecordingStore.MIN_FREE_BYTES), SessionRecordingStore.MAX_KEPT_RECORDINGS
    )
}

private fun formatStartTime(recording: SessionRecording): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(recording.startTimeMillis))
