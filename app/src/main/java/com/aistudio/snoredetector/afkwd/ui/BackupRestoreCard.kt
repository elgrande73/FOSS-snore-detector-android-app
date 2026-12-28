package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.BackupResult
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.schedule.WeeklyBackup
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings card for saving a full backup to a file and restoring one, through the system file
 * picker (Storage Access Framework), so no storage permission is needed.
 */
@Composable
fun BackupRestoreCard(viewModel: SnoreViewModel) {
    val context = LocalContext.current.applicationContext
    val isRunning by SnoreDetectionService.isServiceRunning.collectAsState()
    val progressText by viewModel.backupProgressText.collectAsState()
    val recordingBytes by viewModel.recordingBytes.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshClipStorage() }

    var includeRecordings by rememberSaveable { mutableStateOf(true) }
    var showRestoreConfirmation by rememberSaveable { mutableStateOf(false) }

    val showResult: (BackupResult, String) -> Unit = { result, successText ->
        val text = if (result.success) successText else result.errorMessage ?: context.getString(R.string.file_not_written)
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(uri, includeRecordings) { result ->
                showResult(result, context.resources.count(R.plurals.backup_saved, result.eventCount))
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.restoreBackup(uri) { result ->
                showResult(result, context.resources.count(R.plurals.backup_restored, result.eventCount))
            }
        }
    }

    SettingCard("backup_restore_card") {
        SettingText(stringResource(R.string.backup_text))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.include_recordings, SessionRecordingStore.formatSize(recordingBytes)),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = includeRecordings,
                onCheckedChange = { includeRecordings = it },
                modifier = Modifier.testTag("backup_include_recordings_switch")
            )
        }
        Button(
            onClick = {
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                exportLauncher.launch("SnoreDetector_Backup_$date.zip")
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("backup_export_button"),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(stringResource(R.string.save_backup))
        }
        OutlinedButton(
            onClick = { showRestoreConfirmation = true },
            enabled = !isRunning,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("backup_restore_button"),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(stringResource(R.string.restore_backup))
        }
        if (isRunning) {
            Text(
                text = stringResource(R.string.restore_stop_first),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        WeeklyBackupSection(viewModel)
    }

    if (showRestoreConfirmation) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmation = false },
            title = {
                Text(text = stringResource(R.string.restore_question), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            },
            text = {
                Text(
                    text = stringResource(R.string.restore_text),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRestoreConfirmation = false
                        // Some file providers don't report ZIP files as application/zip
                        restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                    },
                    modifier = Modifier.testTag("backup_restore_confirm_button")
                ) {
                    Text(stringResource(R.string.choose_file))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirmation = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // Modal so that detection can't be started while a restore is replacing the data
    progressText?.let { text ->
        AlertDialog(
            onDismissRequest = { /* non-cancellable while working */ },
            title = {
                Text(text = stringResource(R.string.backup_progress_title), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(36.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(text = text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            },
            confirmButton = {}
        )
    }
}

@Composable
private fun WeeklyBackupSection(viewModel: SnoreViewModel) {
    val context = LocalContext.current.applicationContext
    val state by viewModel.weeklyBackup.collectAsState()
    val recordingBytes by viewModel.recordingBytes.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshWeeklyBackup() } // a backup may have run since

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) {
            viewModel.enableWeeklyBackup(folder) { error ->
                Toast.makeText(context, error ?: context.getString(R.string.weekly_backup_on), Toast.LENGTH_LONG).show()
            }
        }
    }

    LabelledSwitch(
        text = stringResource(R.string.weekly_backup),
        checked = state.folder != null,
        onCheckedChange = { if (it) folderLauncher.launch(null) else viewModel.disableWeeklyBackup() },
        testTag = "weekly_backup_switch"
    )
    Text(
        text = stringResource(R.string.weekly_backup_text, WeeklyBackup.KEEP),
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (state.folder != null) {
        LabelledSwitch(
            text = stringResource(R.string.weekly_backup_recordings, SessionRecordingStore.formatSize(recordingBytes)),
            checked = state.includeRecordings,
            onCheckedChange = viewModel::updateWeeklyBackupRecordings,
            testTag = "weekly_backup_recordings_switch"
        )
        Text(
            text = if (state.lastSuccessMillis == 0L) {
                stringResource(R.string.no_weekly_backup_yet)
            } else {
                stringResource(R.string.last_backup, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.lastSuccessMillis)))
            },
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
        state.lastError?.let {
            Text(
                text = stringResource(R.string.backup_failed_retry, it.removeSuffix(".")),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error
            )
        }
        TextButton(onClick = { folderLauncher.launch(state.folder) }) { Text(stringResource(R.string.change_folder)) }
    }
}

@Composable
private fun LabelledSwitch(text: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, testTag: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(testTag))
    }
}
