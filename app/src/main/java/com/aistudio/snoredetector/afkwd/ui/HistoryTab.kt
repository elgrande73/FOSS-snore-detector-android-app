package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryTab(viewModel: SnoreViewModel) {
    val events by viewModel.hLogs.collectAsState()
    val history by viewModel.history.collectAsState()
    val openedId by viewModel.openedSessionId.collectAsState()
    val problems by viewModel.errorLogs.collectAsState()
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMdjm"), Locale.getDefault()) }
    var wantsProblems by rememberSaveable { mutableStateOf(false) }
    val showsProblems = wantsProblems && problems.isNotEmpty()

    val opened = openedId?.let { id -> history?.sessions?.firstOrNull { it.recorded?.id == id } }
    if (opened != null) {
        SessionTimeline(viewModel, opened, onBack = { viewModel.openSession(null) }, Modifier.padding(horizontal = 16.dp))
        return
    }

    var problemToSave by remember { mutableStateOf<ErrorLog?>(null) }
    var asksToDeleteProblems by remember { mutableStateOf(false) }
    val problemLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val problem = problemToSave
        if (uri != null && problem != null) {
            viewModel.exportErrorLogToUri(problem, uri) { saved ->
                Toast.makeText(context, context.getString(if (saved) R.string.details_saved else R.string.details_not_saved), Toast.LENGTH_SHORT).show()
            }
        }
        problemToSave = null
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Nothing to choose from as long as everything went well
        if (problems.isNotEmpty()) {
            FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !showsProblems,
                    onClick = { wantsProblems = false },
                    label = { Text(stringResource(R.string.episodes)) },
                    modifier = Modifier.testTag("filter_episodes_tab")
                )
                FilterChip(
                    selected = showsProblems,
                    onClick = { wantsProblems = true },
                    label = { Text(stringResource(R.string.problems)) },
                    modifier = Modifier.testTag("filter_errors_tab")
                )
            }
        }
        if (showsProblems) {
            ProblemList(
                problems = problems,
                dateFormatter = dateFormat,
                onShare = { context.startActivity(viewModel.getShareErrorLogIntent(it)) },
                onSave = {
                    problemToSave = it
                    problemLauncher.launch("SnoreDetector_Problem_${it.id}.txt")
                },
                onDelete = viewModel::deleteErrorLog,
                onDeleteAll = { asksToDeleteProblems = true },
                modifier = Modifier.weight(1f)
            )
        } else {
            history?.let { Episodes(viewModel, events, it, Modifier.weight(1f)) }
        }
    }
    if (asksToDeleteProblems) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_problems_question),
            text = stringResource(R.string.delete_problems_text),
            onConfirm = viewModel::clearAllErrorLogs,
            onDismiss = { asksToDeleteProblems = false }
        )
    }
}

@Composable
private fun Episodes(viewModel: SnoreViewModel, events: List<SnoreEvent>, history: History, modifier: Modifier) {
    val sessions = history.sessions
    val intensities = history.intensities
    val playingId by viewModel.playingEventId.collectAsState()
    val playPosition = viewModel.playPosition.collectAsState()
    val isAutoplaying by viewModel.isAutoplaying.collectAsState()
    val isSelecting by viewModel.isMultiSelectMode.collectAsState()
    val selectedIds by viewModel.selectedEventIds.collectAsState()
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    val context = LocalContext.current

    val listState = rememberLazyListState()
    val autoplayScroll = rememberAutoplayScroll(listState, sessions, playingId, isAutoplaying)

    var asksToDelete by remember { mutableStateOf(false) }
    var asksForExport by remember { mutableStateOf(false) }
    var eventToSave by remember { mutableStateOf<SnoreEvent?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(CreateRecording()) { uri ->
        val path = eventToSave?.audioFilePath
        if (uri != null && path != null) {
            viewModel.exportSingleAudio(path, uri) { saved ->
                Toast.makeText(context, context.getString(if (saved) R.string.recording_saved else R.string.recording_not_saved), Toast.LENGTH_SHORT).show()
            }
        }
        eventToSave = null
    }

    DisposableEffect(Unit) {
        viewModel.isEpisodeListOpen = true
        onDispose { viewModel.isEpisodeListOpen = false }
    }

    if (sessions.isEmpty()) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            SettingText(stringResource(R.string.nothing_recorded))
        }
        return
    }

    BackHandler(enabled = isSelecting, onBack = viewModel::clearSelection)
    if (isSelecting) {
        SelectionBar(
            selected = selectedIds.size,
            total = events.size,
            onClose = viewModel::clearSelection,
            onToggleAll = { if (selectedIds.size == events.size) viewModel.clearSelection() else viewModel.selectAllEvents(events) },
            onExport = { asksForExport = true }
        )
    } else {
        ActionBar(
            canPlay = events.any { !it.audioFilePath.isNullOrEmpty() },
            isAutoplaying = isAutoplaying,
            onAutoplay = { viewModel.toggleAutoplay(eventAtListIndex(sessions, listState.firstVisibleItemIndex)) },
            onSelect = { viewModel.toggleMultiSelectMode(true) },
            onExport = { asksForExport = true },
            onDeleteAll = { asksToDelete = true }
        )
    }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().then(autoplayScroll.modifier).testTag("episode_list"),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            sessionItems(sessions, intensities, runningId, onOpenTimeline = { viewModel.openSession(it.recorded?.id) }) { event ->
                SnoreEventCard(
                    event = event,
                    intensity = intensities[event.id],
                    isPlaying = playingId == event.id,
                    onPlay = { viewModel.togglePlayback(event) },
                    playPosition = playPosition,
                    onDrag = viewModel::dragPlayLine,
                    onMove = viewModel::movePlayLine,
                    onShare = {
                        val intent = viewModel.getShareSingleAudioIntent(event)
                        if (intent != null) context.startActivity(intent)
                        else Toast.makeText(context, R.string.recording_gone, Toast.LENGTH_SHORT).show()
                    },
                    onSave = {
                        eventToSave = event
                        saveLauncher.launch(AudioExportManager.formatAudioFileName(event))
                    },
                    onDelete = { viewModel.deleteEvent(event) },
                    isSelected = if (isSelecting) event.id in selectedIds else null,
                    onSelect = { viewModel.toggleEventSelection(event.id) }
                )
            }
        }
        if (isAutoplaying && !autoplayScroll.isFollowing) {
            Button(
                onClick = autoplayScroll::backToCurrent,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .testTag("back_to_current_button")
            ) { Text(stringResource(R.string.back_to_current)) }
        }
    }

    if (asksToDelete) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_history_question),
            text = stringResource(R.string.delete_history_text),
            onConfirm = viewModel::clearAllHistory,
            onDismiss = { asksToDelete = false }
        )
    }
    ExportFlow(
        viewModel = viewModel,
        events = if (isSelecting && selectedIds.isNotEmpty()) events.filter { it.id in selectedIds } else events,
        isOpen = asksForExport,
        onClose = { asksForExport = false }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionBar(
    canPlay: Boolean,
    isAutoplaying: Boolean,
    onAutoplay: () -> Unit,
    onSelect: () -> Unit,
    onExport: () -> Unit,
    onDeleteAll: () -> Unit
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (canPlay) FilterChip(
            selected = isAutoplaying,
            onClick = onAutoplay,
            label = { Text(stringResource(if (isAutoplaying) R.string.stop_autoplay else R.string.autoplay)) },
            leadingIcon = { Icon(if (isAutoplaying) AppIcons.Stop else Icons.Default.PlayArrow, contentDescription = null) },
            modifier = Modifier.align(Alignment.CenterVertically).testTag("autoplay_button")
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onExport, modifier = Modifier.testTag("export_csv_button")) { Text(stringResource(R.string.export)) }
            Box {
                IconButton(onClick = { isMenuOpen = true }, modifier = Modifier.testTag("history_menu_button")) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_actions))
                }
                DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.select_episodes)) },
                        onClick = {
                            isMenuOpen = false
                            onSelect()
                        },
                        modifier = Modifier.testTag("multi_select_toggle_button")
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete_history), color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            isMenuOpen = false
                            onDeleteAll()
                        },
                        modifier = Modifier.testTag("clear_history_button")
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionBar(selected: Int, total: Int, onClose: () -> Unit, onToggleAll: () -> Unit, onExport: () -> Unit) {
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose, modifier = Modifier.testTag("exit_selection_button")) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.stop_selecting))
            }
            SettingTitle(stringResource(R.string.selected_count, selected))
        }
        Row {
            TextButton(onClick = onToggleAll, modifier = Modifier.testTag("select_all_button")) { Text(stringResource(if (selected == total) R.string.none else R.string.select_all)) }
            TextButton(onClick = onExport, enabled = selected > 0, modifier = Modifier.testTag("export_selected_button")) { Text(stringResource(R.string.export)) }
        }
    }
}

/** Asks what to export and where to, shows the progress and says how it went. */
@Composable
private fun ExportFlow(viewModel: SnoreViewModel, events: List<SnoreEvent>, isOpen: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val isExporting by viewModel.exportInProgress.collectAsState()
    val progress by viewModel.exportProgressText.collectAsState()
    val summary by viewModel.exportSummary.collectAsState()

    val tableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) viewModel.exportCsv(events, uri) { saved ->
            Toast.makeText(context, context.getString(if (saved) R.string.table_saved else R.string.table_not_saved), Toast.LENGTH_SHORT).show()
        }
    }
    val everythingLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportZipBundle(events, uri, includeCsv = true, includeAudio = true, onComplete = {})
    }
    val recordingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportZipBundle(events, uri, includeCsv = false, includeAudio = true, onComplete = {})
    }

    if (isOpen) {
        ExportDialog(
            entries = events.size,
            onChoose = { kind ->
                onClose()
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                when (kind) {
                    ExportKind.EVERYTHING -> everythingLauncher.launch("SnoreDetector_Export_$date.zip")
                    ExportKind.RECORDINGS -> recordingsLauncher.launch("SnoreDetector_Audio_$date.zip")
                    ExportKind.TABLE -> tableLauncher.launch("SnoreDetector_Episodes_$date.csv")
                    ExportKind.SHARE_TABLE -> viewModel.shareTable(events) { intent ->
                        if (intent != null) context.startActivity(intent)
                        else Toast.makeText(context, R.string.table_not_saved, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = onClose
        )
    }
    if (isExporting) ExportProgressDialog(progress ?: stringResource(R.string.writing_files))
    summary?.let { ExportSummaryDialog(it, onDismiss = viewModel::dismissExportSummary) }
}
