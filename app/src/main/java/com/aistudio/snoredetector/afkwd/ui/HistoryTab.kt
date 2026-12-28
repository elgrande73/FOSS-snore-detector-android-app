package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryFilter
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.usesHearingScale
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryTab(viewModel: SnoreViewModel) {
    val events by viewModel.hLogs.collectAsState()
    val history by viewModel.history.collectAsState()
    val timeline by viewModel.openedTimeline.collectAsState()
    val filter by viewModel.historyFilter.collectAsState()
    val problems by viewModel.errorLogs.collectAsState()
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMdjm"), Locale.getDefault()) }
    var wantsProblems by rememberSaveable { mutableStateOf(false) }
    val showsProblems = wantsProblems && problems.isNotEmpty()

    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (runningId != null) LaunchedEffect(lifecycle) {
        // Otherwise the night that is going on would be up to a minute behind the dashboard. Not with
        // the screen off: whoever falls asleep here would keep the phone busy all night
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                SnoreDetectionService.saveSoon()
                delay(5_000)
            }
        }
    }

    val opened = history?.nights?.firstOrNull { night -> night.sessions.any { it.recorded != null && it.recorded.id in timeline?.sessionIds.orEmpty() } }
    if (opened != null) {
        SessionTimeline(viewModel, opened, history!!, timeline?.focus, onBack = viewModel::closeTimeline, Modifier.padding(horizontal = 16.dp))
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
        val hasNights = history?.nights.orEmpty().isNotEmpty()
        if (hasNights || problems.isNotEmpty()) FlowRow(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((kind, label) in FILTERS) FilterChip(
                selected = !showsProblems && filter == kind,
                onClick = {
                    wantsProblems = false
                    viewModel.showInHistory(kind)
                },
                label = { Text(stringResource(label)) },
                modifier = Modifier.testTag("filter_${kind.name.lowercase()}")
            )
            // Only if there were any
            if (problems.isNotEmpty()) FilterChip(
                selected = showsProblems,
                onClick = { wantsProblems = true },
                label = { Text(stringResource(R.string.problems)) },
                modifier = Modifier.testTag("filter_errors_tab")
            )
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
            history?.let { Nights(viewModel, events, it, filter, Modifier.weight(1f)) }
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

private val FILTERS = listOf(HistoryFilter.ALL to R.string.filter_all, HistoryFilter.SNORING to R.string.filter_snoring, HistoryFilter.QUIET to R.string.filter_quiet)

@Composable
private fun Nights(viewModel: SnoreViewModel, events: List<SnoreEvent>, history: History, filter: HistoryFilter, modifier: Modifier) {
    val sessions = history.sessions
    val intensities = history.intensities
    val sounds = history.sounds
    val playingId by viewModel.playingEventId.collectAsState()
    val playPosition = viewModel.playPosition.collectAsState()
    val isAutoplaying by viewModel.isAutoplaying.collectAsState()
    val selection by viewModel.selection.collectAsState()
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    val context = LocalContext.current

    val openNights by viewModel.openNights.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val playedQuiet by viewModel.playedQuiet.collectAsState()
    val rows = remember(history, filter, openNights, selection != null) { historyRows(history, filter, openNights, isSelecting = selection != null) }
    val listState = rememberLazyListState()
    val autoplayScroll = rememberAutoplayScroll(listState, rows, playingId, isAutoplaying)

    var asksToDelete by remember { mutableStateOf(false) }
    var asksToDeleteSelected by remember { mutableStateOf(false) }
    var asksForExport by remember { mutableStateOf(false) }
    var eventToSave by remember { mutableStateOf<SnoreEvent?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(CreateRecording()) { uri ->
        val event = eventToSave
        if (uri != null && event != null) {
            viewModel.exportRecording(event, uri) { saved ->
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

    val selected = selection
    BackHandler(enabled = selected != null, onBack = viewModel::clearSelection)
    if (selected != null) {
        val isEverything = selected == Selection.all(sessions, runningId, filter)
        SelectionBar(
            selection = selected,
            // A session without snoring is an entry too
            count = selected.events.size + sessions.count { it.events.isEmpty() && selected.contains(it) },
            isEverything = isEverything,
            onClose = viewModel::clearSelection,
            onToggleAll = { if (isEverything) viewModel.startSelecting() else viewModel.selectAll() },
            onExport = { asksForExport = true },
            onDelete = { asksToDeleteSelected = true }
        )
    } else {
        ActionBar(
            canPlay = sounds.isNotEmpty() && filter != HistoryFilter.QUIET,
            isAutoplaying = isAutoplaying,
            onAutoplay = { viewModel.toggleAutoplay(rows.eventFrom(listState.firstVisibleItemIndex)) },
            onSelect = { viewModel.startSelecting() },
            onExport = { asksForExport = true },
            onDeleteAll = { asksToDelete = true }
        )
    }

    val nowhere = remember { mutableStateOf<Long?>(null) }
    val EpisodeCard: @Composable (NightEntry.Snoring, (() -> Unit)?) -> Unit = { entry, onOpenTimeline ->
        val event = entry.event
        SnoreEventCard(
            event = event,
            intensity = intensities[event.id],
            seconds = entry.seconds,
            sound = sounds[event.id],
            isPlaying = playingId == event.id,
            onPlay = { viewModel.togglePlayback(event) },
            // The recordings of a whole night overlap a little
            playPosition = if (playedQuiet == null) playPosition else nowhere,
            onDrag = viewModel::dragPlayLine,
            onMove = viewModel::movePlayLine,
            onShare = {
                viewModel.shareRecording(event) { intent ->
                    if (intent != null) context.startActivity(intent)
                    else Toast.makeText(context, R.string.recording_gone, Toast.LENGTH_SHORT).show()
                }
            },
            onSave = {
                eventToSave = event
                viewModel.recordingName(event)?.let(saveLauncher::launch)
            },
            onDelete = { viewModel.deleteEvent(event) },
            onOpenTimeline = onOpenTimeline,
            isSelected = selected?.let { event.id in it.events },
            onSelect = { viewModel.toggleSelected(event) },
            onStartSelecting = { viewModel.startSelecting(event) }
        )
    }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().then(autoplayScroll.modifier).testTag("episode_list"),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                when (row) {
                    is HistoryRow.Night -> NightHeader(
                        row.night, row.isOpen, showDivider = index > 0, intensities,
                        isRunning = row.night.sessions.any { it.recorded != null && it.recorded.id == runningId },
                        onToggle = { viewModel.toggleNight(row.night) },
                        onOpenTimeline = timelineOf(row.night)?.let { ids -> { viewModel.openTimeline(ids) } },
                        isSelected = selected?.contains(row.night, runningId),
                        canBeSelected = row.night.sessions.any { it.recorded?.id != runningId },
                        onSelect = { viewModel.toggleSelected(row.night) },
                        onStartSelecting = { viewModel.startSelecting(row.night) }
                    )
                    is HistoryRow.Session -> SessionRow(row.session, selected?.contains(row.session) == true, isRunning = row.session.recorded?.id == runningId) { viewModel.toggleSelected(row.session) }
                    is HistoryRow.Entry -> {
                        // Whoever is ticking entries doesn't want to go anywhere else
                        val ids = if (selected == null) timelineOf(row.night) else null
                        val entry = row.entry
                        val onOpenTimeline = ids?.let { { viewModel.openTimeline(it, entry.startMillis..entry.endMillis) } }
                        when (entry) {
                            is NightEntry.Snoring -> EpisodeCard(entry, onOpenTimeline)
                            is NightEntry.Quiet -> {
                                val isPlayed = entry.sound != null && playedQuiet == entry.sound.startMillis
                                QuietRow(
                                    entry, onOpenTimeline, isPlaying = isPlaying && isPlayed, onPlay = { entry.sound?.let(viewModel::togglePlayback) },
                                    playPosition = playPosition.takeIf { isPlayed }, onDrag = viewModel::dragPlayLine, onMove = viewModel::movePlayLine
                                )
                            }
                            is NightEntry.NotMonitored -> NotMonitoredRow(entry)
                        }
                    }
                }
            }
            if (rows.isEmpty()) item { SettingText(stringResource(R.string.no_snoring_detected)) }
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
    if (asksToDeleteSelected && selected != null) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_selected_question),
            text = deletionText(currentResources(), selected, events),
            onConfirm = viewModel::deleteSelected,
            onDismiss = { asksToDeleteSelected = false }
        )
    }
    ExportFlow(
        viewModel = viewModel,
        events = if (selected != null && selected.events.isNotEmpty()) events.filter { it.id in selected.events } else events,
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
    // The rest stays in its place when the filter leaves nothing to play
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (canPlay) Arrangement.SpaceBetween else Arrangement.End) {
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
private fun SelectionBar(
    selection: Selection,
    count: Int,
    isEverything: Boolean,
    onClose: () -> Unit,
    onToggleAll: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose, modifier = Modifier.testTag("exit_selection_button")) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.stop_selecting))
            }
            SettingTitle(stringResource(R.string.selected_count, count))
        }
        FlowRow {
            TextButton(onClick = onToggleAll, modifier = Modifier.testTag("select_all_button")) { Text(stringResource(if (isEverything) R.string.none else R.string.select_all)) }
            TextButton(onClick = onExport, enabled = selection.events.isNotEmpty(), modifier = Modifier.testTag("export_selected_button")) { Text(stringResource(R.string.export)) }
            TextButton(
                onClick = onDelete,
                enabled = !selection.isEmpty,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("delete_selected_button")
            ) { Text(stringResource(R.string.delete)) }
        }
    }
}

/** The sessions of a night whose sounds are known, or null if there are none. */
private fun timelineOf(night: HistoryNight): List<Long>? = night.sessions.mapNotNull { it.recorded }.filter { it.usesHearingScale }.map { it.id }.ifEmpty { null }

/** What will be gone, for example "3 episodes and 1 session with all its episodes". */
private fun deletionText(resources: Resources, selection: Selection, events: List<SnoreEvent>): String {
    val single = events.count { it.id in selection.events && it.sessionId !in selection.sessions }
    val parts = listOfNotNull(
        single.takeIf { it > 0 }?.let { resources.count(R.plurals.episode_count, it) },
        selection.sessions.size.takeIf { it > 0 }?.let { resources.count(R.plurals.whole_session_count, it) }
    )
    val text = resources.getString(R.string.delete_selected_text, if (parts.size == 2) resources.getString(R.string.both_of, parts[0], parts[1]) else parts.joinToString())
    // The time stays, so that the night remains complete
    return if (single > 0) text + " " + resources.getString(R.string.deleted_time_text) else text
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
