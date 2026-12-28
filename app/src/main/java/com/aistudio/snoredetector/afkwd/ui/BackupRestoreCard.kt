package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.BackupContent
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
    val space by viewModel.recordingSpace.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshClipStorage() }

    var content by rememberSaveable { mutableStateOf(BackupContent.EPISODES) }
    var showRestoreConfirmation by rememberSaveable { mutableStateOf(false) }

    val showResult: (BackupResult, String) -> Unit = { result, successText ->
        val text = if (result.success) successText else result.errorMessage ?: context.getString(R.string.file_not_written)
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(uri, content) { result ->
                showResult(result, context.resources.count(R.plurals.backup_saved, result.eventCount))
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.restoreBackup(uri) { result ->
                viewModel.refreshClipStorage()
                showResult(result, context.resources.count(R.plurals.backup_restored, result.eventCount))
            }
        }
    }

    SettingCard("backup_restore_card") {
        SettingText(stringResource(R.string.backup_text))
        ContentChoice(content, { content = it }, "backup") { space.backups[it]?.let(SessionRecordingStore::formatSize) }
        Button(
            onClick = {
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                exportLauncher.launch("SnoreDetector_Backup_$date.zip")
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("backup_export_button")
        ) {
            Text(stringResource(R.string.save_backup))
        }
        OutlinedButton(
            onClick = { showRestoreConfirmation = true },
            enabled = !isRunning,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("backup_restore_button")
        ) {
            Text(stringResource(R.string.restore_backup))
        }
        if (isRunning) {
            SettingText(stringResource(R.string.restore_stop_first))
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
                // Whole nights take minutes, and Android stops an app that isn't in use
                val view = LocalView.current
                DisposableEffect(view) {
                    view.keepScreenOn = true
                    onDispose { view.keepScreenOn = false }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(36.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("backup_progress"))
                        SettingText(stringResource(R.string.backup_keep_open))
                    }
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
    val space by viewModel.recordingSpace.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshWeeklyBackup() } // a backup may have run since

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) {
            viewModel.enableWeeklyBackup(folder) { error ->
                Toast.makeText(context, error ?: context.getString(R.string.weekly_backup_on), Toast.LENGTH_LONG).show()
            }
        }
    }

    SwitchRow(
        title = stringResource(R.string.weekly_backup),
        text = stringResource(R.string.weekly_backup_text, WeeklyBackup.KEEP),
        checked = state.folder != null,
        onCheckedChange = { if (it) folderLauncher.launch(null) else viewModel.disableWeeklyBackup() },
        testTag = "weekly_backup_switch"
    )
    if (state.folder != null) {
        // All that are kept, because that is what the folder needs room for
        ContentChoice(state.content, viewModel::updateWeeklyBackup, "weekly_backup") { content ->
            space.backups[content]?.let { stringResource(R.string.size_of_backups, SessionRecordingStore.formatSize(WeeklyBackup.KEEP * it), WeeklyBackup.KEEP) }
        }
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

/**
 * What a backup has of the recordings.
 *
 * @param size how much room that takes, or null until it is known
 */
@Composable
private fun ContentChoice(chosen: BackupContent, onChange: (BackupContent) -> Unit, testTag: String, size: @Composable (BackupContent) -> String?) {
    Column(Modifier.selectableGroup()) {
        for (content in BackupContent.entries) Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .selectable(content == chosen, role = Role.RadioButton) { onChange(content) }
                .testTag("${testTag}_${content.name.lowercase()}"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = content == chosen, onClick = null)
            val name = stringResource(
                when (content) {
                    BackupContent.NO_RECORDINGS -> R.string.backup_no_recordings
                    BackupContent.EPISODES -> R.string.backup_episodes
                    BackupContent.EVERYTHING -> R.string.backup_everything
                }
            )
            val room = if (content == BackupContent.NO_RECORDINGS) null else size(content)
            Text(
                if (room == null) name else stringResource(R.string.with_size, name, room).withWholeNumbers(),
                fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
