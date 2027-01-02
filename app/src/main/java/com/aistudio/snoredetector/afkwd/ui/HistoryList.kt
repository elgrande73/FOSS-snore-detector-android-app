package com.aistudio.snoredetector.afkwd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryFilter
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightPiece
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

private val FILTERS = listOf(HistoryFilter.ALL to R.string.filter_all, HistoryFilter.SNORING to R.string.filter_snoring, HistoryFilter.QUIET to R.string.section_quiet)

/**
 * Every night as a list. The rows of an open night are its sections, the newest one first as everywhere.
 * Several entries can be selected.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightList(viewModel: SnoreViewModel, history: History, rows: List<HistoryRow>, listState: LazyListState, isSearchOpen: Boolean, onExport: () -> Unit, onDeleteSelected: () -> Unit, onDoctor: () -> Unit, modifier: Modifier = Modifier) {
    val intensities = history.intensities
    val sounds = history.sounds
    val filter by viewModel.historyFilter.collectAsState()
    val playingId by viewModel.playingEventId.collectAsState()
    val playPosition = viewModel.playPosition.collectAsState()
    val isAutoplaying by viewModel.isAutoplaying.collectAsState()
    val selection by viewModel.selection.collectAsState()
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val playedQuiet by viewModel.playedQuiet.collectAsState()
    val autoplayScroll = rememberAutoplayScroll(listState, rows, playingId, isAutoplaying)
    val actions = rememberSectionActions(viewModel)

    DisposableEffect(Unit) {
        viewModel.isEpisodeListOpen = true
        onDispose { viewModel.isEpisodeListOpen = false }
    }

    val selected = selection
    BackHandler(enabled = selected != null, onBack = viewModel::clearSelection)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((kind, label) in FILTERS) FilterChip(
            selected = filter.kind == kind,
            onClick = { viewModel.showInHistory(kind) },
            label = { Text(stringResource(label)) },
            modifier = Modifier.testTag("filter_${kind.name.lowercase()}")
        )
        // The last one, so that the others stay in their place when there is nothing to play
        if (selected == null && sounds.isNotEmpty() && filter.kind != HistoryFilter.QUIET) FilterChip(
            selected = isAutoplaying,
            onClick = {
                val shown = listState.layoutInfo.visibleItemsInfo.mapNotNull { rows.getOrNull(it.index)?.event }
                // Where it was paused, if that is still on the screen
                viewModel.toggleAutoplay(shown.firstOrNull(viewModel::isPausedIn) ?: rows.eventFrom(listState.firstVisibleItemIndex))
            },
            label = { Text(stringResource(if (isAutoplaying) R.string.stop_autoplay else R.string.autoplay)) },
            leadingIcon = { Icon(if (isAutoplaying) AppIcons.Stop else Icons.Default.PlayArrow, contentDescription = null) },
            modifier = Modifier.testTag("autoplay_button")
        )
    }
    if (isSearchOpen) SearchPanel(history, filter) { text, heard ->
        viewModel.searchHistory(text, heard)
        listState.requestScrollToItem(0)
    }
    if (selected != null) {
        val isEverything = selected == Selection.all(history.nights, runningId, filter)
        SelectionBar(
            selection = selected,
            count = selected.count(history.nights),
            isEverything = isEverything,
            onClose = viewModel::clearSelection,
            onToggleAll = { if (isEverything) viewModel.startSelecting() else viewModel.selectAll() },
            onExport = onExport,
            onDelete = onDeleteSelected
        )
    }

    val nowhere = remember { mutableStateOf<Long?>(null) }
    val EpisodeCard: @Composable (HistoryNight, NightEntry.Snoring, (() -> Unit)?) -> Unit = { night, entry, onAnalyse ->
        val event = entry.event
        val canDelete = night.canDelete(entry, runningId)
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
            onShare = { actions.share(NightPiece(night, entry)) },
            onSave = { actions.save(NightPiece(night, entry)) },
            onDelete = if (canDelete) ({ actions.delete(NightPiece(night, entry)) }) else null,
            note = night.noteOf(entry),
            onNote = { actions.note(NightPiece(night, entry)) },
            onAnalyse = onAnalyse,
            isSelected = if (canDelete) selected?.contains(entry) else null,
            onSelect = { viewModel.toggleSelected(night, entry) },
            onStartSelecting = if (canDelete && selected == null) ({ viewModel.startSelecting(entry) }) else null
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
                        row.night, loadTrace(viewModel, row.night.sessions), row.isOpen, showDivider = index > 0, intensities,
                        isRunning = row.night.sessions.any { it.isRunning(runningId) }, ear = viewModel.ear,
                        onToggle = { viewModel.toggleNight(row.night) },
                        onDoctor = onDoctor,
                        onAnalyse = row.night.tracedSessions.ifEmpty { null }?.let { ids -> { viewModel.openAnalysis(ids) } },
                        isSelected = selected?.contains(row.night, runningId, filter),
                        canBeSelected = row.night.sessions.any { !it.isRunning(runningId) },
                        onSelect = { viewModel.toggleSelected(row.night) },
                        onStartSelecting = { viewModel.startSelecting(row.night) }
                    )
                    is HistoryRow.Session -> SessionRow(row.session, selected?.contains(row.night, row.session, filter) == true, isRunning = row.session.isRunning(runningId)) { viewModel.toggleSelected(row.night, row.session) }
                    is HistoryRow.Entry -> {
                        // Whoever is ticking entries doesn't want to go anywhere else
                        val ids = if (selected == null) row.night.tracedSessions.ifEmpty { null } else null
                        val entry = row.entry
                        val onAnalyse = ids?.let { { viewModel.openAnalysis(it, entry.startMillis..entry.endMillis) } }
                        when (entry) {
                            is NightEntry.Snoring -> EpisodeCard(row.night, entry, onAnalyse)
                            is NightEntry.Quiet -> {
                                val isPlayed = entry.sound != null && playedQuiet == entry.sound.startMillis
                                val canDelete = row.night.canDelete(entry, runningId)
                                SectionRow(
                                    entry, onAnalyse, isPlaying = isPlaying && isPlayed, onPlay = { entry.sound?.let(viewModel::togglePlayback) },
                                    playPosition = playPosition.takeIf { isPlayed }, onDrag = viewModel::dragPlayLine, onMove = viewModel::movePlayLine,
                                    isSelected = if (canDelete) selected?.contains(entry) else null, onSelect = { viewModel.toggleSelected(row.night, entry) },
                                    onStartSelecting = if (canDelete && selected == null) ({ viewModel.startSelecting(entry) }) else null,
                                    hasNote = row.night.noteOf(entry) != null
                                ) { QuietDetails(NightPiece(row.night, entry), actions, onAnalyse, canDelete) }
                            }
                            is NightEntry.NotMonitored -> SectionRow(entry, onAnalyse)
                        }
                    }
                }
            }
            if (rows.isEmpty()) item { SettingText(stringResource(if (filter.isSearching) R.string.nothing_found else R.string.no_snoring_detected), Modifier.testTag("nothing_found")) }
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
}

/** What a tap opens below time without snoring, like the details of an episode. */
@Composable
private fun QuietDetails(piece: NightPiece, actions: SectionActions, onAnalyse: (() -> Unit)?, canDelete: Boolean) {
    val start = piece.times.first
    val note = piece.entry?.let(piece.night::noteOf)
    if (note != null) NoteText(note)
    EntryActions(
        *listOfNotNull(
            onAnalyse?.let { Triple(stringResource(R.string.analysis), "show_in_analysis_$start", it) },
            if (piece.sound != null) Triple(stringResource(R.string.share), "share_quiet_$start") { actions.share(piece) } else null,
            if (piece.sound != null) Triple(stringResource(R.string.save), "save_quiet_$start") { actions.save(piece) } else null,
            Triple(stringResource(R.string.note), "note_quiet_$start") { actions.note(piece) },
            if (canDelete) Triple(stringResource(R.string.delete), "delete_quiet_$start") { actions.delete(piece) } else null
        ).toTypedArray()
    )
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
            TextButton(onClick = onExport, enabled = selection.canExport, modifier = Modifier.testTag("export_selected_button")) { Text(stringResource(R.string.export)) }
            TextButton(
                onClick = onDelete,
                enabled = selection.canDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("delete_selected_button")
            ) { Text(stringResource(R.string.delete)) }
        }
    }
}
