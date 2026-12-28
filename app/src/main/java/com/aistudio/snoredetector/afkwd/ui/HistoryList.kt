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
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

private val FILTERS = listOf(HistoryFilter.ALL to R.string.filter_all, HistoryFilter.SNORING to R.string.filter_snoring, HistoryFilter.QUIET to R.string.filter_quiet)

/**
 * Every night as a list, the newest one first. The rows of an open night are its sections, from top to
 * bottom like in a diary. Several entries can be selected.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightList(viewModel: SnoreViewModel, history: History, rows: List<HistoryRow>, listState: LazyListState, onExport: () -> Unit, onDeleteSelected: () -> Unit, modifier: Modifier = Modifier) {
    val sessions = history.sessions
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
    val actions = rememberEpisodeActions(viewModel)

    DisposableEffect(Unit) {
        viewModel.isEpisodeListOpen = true
        onDispose { viewModel.isEpisodeListOpen = false }
    }

    val selected = selection
    BackHandler(enabled = selected != null, onBack = viewModel::clearSelection)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((kind, label) in FILTERS) FilterChip(
            selected = filter == kind,
            onClick = { viewModel.showInHistory(kind) },
            label = { Text(stringResource(label)) },
            modifier = Modifier.testTag("filter_${kind.name.lowercase()}")
        )
        // The last one, so that the others stay in their place when there is nothing to play
        if (selected == null && sounds.isNotEmpty() && filter != HistoryFilter.QUIET) FilterChip(
            selected = isAutoplaying,
            onClick = { viewModel.toggleAutoplay(rows.eventFrom(listState.firstVisibleItemIndex)) },
            label = { Text(stringResource(if (isAutoplaying) R.string.stop_autoplay else R.string.autoplay)) },
            leadingIcon = { Icon(if (isAutoplaying) AppIcons.Stop else Icons.Default.PlayArrow, contentDescription = null) },
            modifier = Modifier.testTag("autoplay_button")
        )
    }
    if (selected != null) {
        val isEverything = selected == Selection.all(sessions, runningId, filter)
        SelectionBar(
            selection = selected,
            // A session without snoring is an entry too
            count = selected.events.size + sessions.count { it.events.isEmpty() && selected.contains(it) },
            isEverything = isEverything,
            onClose = viewModel::clearSelection,
            onToggleAll = { if (isEverything) viewModel.startSelecting() else viewModel.selectAll() },
            onExport = onExport,
            onDelete = onDeleteSelected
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
            onShare = { actions.share(event) },
            onSave = { actions.save(event) },
            onDelete = { actions.delete(event) },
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
                        row.night, loadTrace(viewModel, row.night.sessions), row.isOpen, showDivider = index > 0, intensities,
                        isRunning = row.night.sessions.any { it.recorded != null && it.recorded.id == runningId },
                        onToggle = { viewModel.toggleNight(row.night) },
                        onOpenTimeline = row.night.tracedSessions.ifEmpty { null }?.let { ids -> { viewModel.openTimeline(ids) } },
                        isSelected = selected?.contains(row.night, runningId),
                        canBeSelected = row.night.sessions.any { it.recorded?.id != runningId },
                        onSelect = { viewModel.toggleSelected(row.night) },
                        onStartSelecting = { viewModel.startSelecting(row.night) }
                    )
                    is HistoryRow.Session -> SessionRow(row.session, selected?.contains(row.session) == true, isRunning = row.session.recorded?.id == runningId) { viewModel.toggleSelected(row.session) }
                    is HistoryRow.Entry -> {
                        // Whoever is ticking entries doesn't want to go anywhere else
                        val ids = if (selected == null) row.night.tracedSessions.ifEmpty { null } else null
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
