package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryExport
import com.aistudio.snoredetector.afkwd.data.HistoryView
import com.aistudio.snoredetector.afkwd.data.ToDelete
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** Every night, as charts or as a list. Problems have a list of their own, if there were any. */
@Composable
fun HistoryTab(viewModel: SnoreViewModel, onDoctor: () -> Unit = {}) {
    val history by viewModel.history.collectAsState()
    val analysis by viewModel.openedAnalysis.collectAsState()
    val view by viewModel.historyView.collectAsState()
    val filter by viewModel.historyFilter.collectAsState()
    val selection by viewModel.selection.collectAsState()
    val openNights by viewModel.openNights.collectAsState()
    val problems by viewModel.errorLogs.collectAsState()
    val context = LocalContext.current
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

    // Here, so that whoever comes back from the analysis or changes the view is still at the same night
    val shown = if (selection != null) HistoryView.LIST else view
    val rows = remember(history, filter, openNights, selection != null) { history?.let { historyRows(it, filter, openNights, isSelecting = selection != null) }.orEmpty() }
    val nights = history?.nights.orEmpty()
    val chartState = rememberLazyListState()
    val listState = rememberLazyListState()
    fun showNewest() {
        wantsProblems = false
        chartState.requestScrollToItem(0)
        listState.requestScrollToItem(0)
    }
    LaunchedEffect(viewModel) { viewModel.wantsNewestNight.collect { showNewest() } }
    // Whoever comes back is where they were, until something newer was measured
    val newest = history?.sessions?.firstOrNull()?.startMillis
    var lastSeen by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(newest) {
        val before = lastSeen
        if (newest == null || before != null && newest <= before) return@LaunchedEffect
        lastSeen = newest
        if (before != null) showNewest()
    }
    var lastShown by remember { mutableStateOf(shown) }
    LaunchedEffect(shown) {
        if (lastShown == shown) return@LaunchedEffect
        lastShown = shown
        if (shown == HistoryView.LIST) listState.scrollToItem(rows.indexOfNight(nights.getOrNull(chartState.firstVisibleItemIndex)))
        else chartState.scrollToItem(maxOf(0, nights.indexOf(rows.nightAt(listState.firstVisibleItemIndex))))
    }

    val opened = nights.firstOrNull { night -> night.sessions.any { it.recorded != null && it.recorded.id in analysis?.sessionIds.orEmpty() } }
    if (opened != null) {
        NightAnalysis(viewModel, opened, analysis?.focus, onBack = viewModel::closeAnalysis, onDoctor = onDoctor)
        return
    }

    var problemToSave by remember { mutableStateOf<ErrorLog?>(null) }
    var asksToDeleteProblems by remember { mutableStateOf(false) }
    var asksToDeleteAll by remember { mutableStateOf(false) }
    var asksToDeleteSelected by remember { mutableStateOf(false) }
    var asksForExport by remember { mutableStateOf(false) }
    var isSearchOpen by rememberSaveable { mutableStateOf(filter.isSearching) }
    val chooseProblemFile = rememberFilePicker(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val problem = problemToSave
        if (uri != null && problem != null) {
            viewModel.exportErrorLogToUri(problem, uri) { saved ->
                Toast.makeText(context, context.getString(if (saved) R.string.details_saved else R.string.details_not_saved), Toast.LENGTH_SHORT).show()
            }
        }
        problemToSave = null
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (nights.isNotEmpty() || problems.isNotEmpty()) HistoryBar(
            view = shown.takeUnless { showsProblems },
            onView = {
                wantsProblems = false
                viewModel.showHistoryAs(it)
            },
            onProblems = if (problems.isEmpty()) null else ({ wantsProblems = true }),
            menu = {
                if (!showsProblems && shown == HistoryView.LIST && nights.isNotEmpty()) IconButton(
                    onClick = {
                        if (isSearchOpen) viewModel.searchHistory("")
                        isSearchOpen = !isSearchOpen
                    },
                    modifier = Modifier.testTag("search_button")
                ) {
                    Icon(
                        Icons.Default.Search, contentDescription = stringResource(if (isSearchOpen) R.string.close_search else R.string.search),
                        tint = if (isSearchOpen) MaterialTheme.colorScheme.primary else LocalContentColor.current
                    )
                }
                if (!showsProblems && selection == null && nights.isNotEmpty()) HistoryMenu(
                    onExport = { asksForExport = true },
                    onSelect = { viewModel.startSelecting() },
                    onDeleteAll = { asksToDeleteAll = true }
                )
            }
        )
        val known = history
        when {
            showsProblems -> ProblemList(
                problems = problems,
                dateFormatter = remember { SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMdjm"), Locale.getDefault()) },
                onShare = { context.startActivity(viewModel.getShareErrorLogIntent(it)) },
                onSave = {
                    problemToSave = it
                    chooseProblemFile("SnoreDetector_Problem_${it.id}.txt")
                },
                onDelete = viewModel::deleteErrorLog,
                onDeleteAll = { asksToDeleteProblems = true },
                modifier = Modifier.weight(1f)
            )
            known == null -> Unit
            nights.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { SettingText(stringResource(R.string.nothing_recorded)) }
            shown == HistoryView.CHART -> NightCharts(viewModel, known, chartState, onDoctor, Modifier.weight(1f))
            else -> NightList(viewModel, known, rows, listState, isSearchOpen, onExport = { asksForExport = true }, onDeleteSelected = { asksToDeleteSelected = true }, onDoctor = onDoctor, Modifier.weight(1f))
        }
    }

    if (asksToDeleteProblems) ConfirmDeleteDialog(
        title = stringResource(R.string.delete_problems_question),
        text = stringResource(R.string.delete_problems_text),
        onConfirm = viewModel::clearAllErrorLogs,
        onDismiss = { asksToDeleteProblems = false }
    )
    if (asksToDeleteAll) ConfirmDeleteDialog(
        title = stringResource(R.string.delete_history_question),
        text = stringResource(R.string.delete_history_text),
        onConfirm = viewModel::clearAllHistory,
        onDismiss = { asksToDeleteAll = false }
    )
    val selected = selection
    if (asksToDeleteSelected && selected != null) {
        val what = remember(history, selected) { ToDelete.of(history ?: History(), selected) }
        DeleteDialog(what, countText(currentResources(), what), onChoose = { viewModel.deleteSelected(what, it) }, onDismiss = { asksToDeleteSelected = false })
    }
    // Worked out only if somebody wants to export, because a year has thousands of entries
    val export = remember(history, selection) { lazy { history?.toExport(selection) ?: HistoryExport() } }
    ExportFlow(viewModel, export, isOpen = asksForExport, onClose = { asksForExport = false })
}

/** How to look at the nights, and what can be done with all of them. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun HistoryBar(
    /** Null while the problems are shown. */
    view: HistoryView?,
    onView: (HistoryView) -> Unit,
    /** Null if there are none. */
    onProblems: (() -> Unit)?,
    menu: @Composable () -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow {
                VIEWS.forEachIndexed { index, (kind, label) ->
                    SegmentedButton(
                        selected = view == kind,
                        onClick = { onView(kind) },
                        shape = SegmentedButtonDefaults.itemShape(index, VIEWS.size),
                        modifier = Modifier.testTag("view_${kind.name.lowercase()}")
                    ) { Text(stringResource(label), fontSize = cappedSp(14f, maxScale = 1.3f)) }
                }
            }
            if (onProblems != null) FilterChip(
                selected = view == null,
                onClick = onProblems,
                label = { Text(stringResource(R.string.problems)) },
                modifier = Modifier.align(Alignment.CenterVertically).testTag("filter_errors_tab")
            )
        }
        menu()
    }
}

private val VIEWS = listOf(HistoryView.CHART to R.string.view_chart, HistoryView.LIST to R.string.view_list)

@Composable
private fun HistoryMenu(onExport: () -> Unit, onSelect: () -> Unit, onDeleteAll: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    @Composable
    fun Item(@StringRes text: Int, testTag: String, color: Color = Color.Unspecified, action: () -> Unit) = DropdownMenuItem(
        text = { Text(stringResource(text), color = color) },
        onClick = {
            isOpen = false
            action()
        },
        modifier = Modifier.testTag(testTag)
    )
    Box {
        IconButton(onClick = { isOpen = true }, modifier = Modifier.testTag("history_menu_button")) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_actions))
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            Item(R.string.export, "export_csv_button", action = onExport)
            Item(R.string.select_episodes, "multi_select_toggle_button", action = onSelect)
            Item(R.string.delete_history, "clear_history_button", MaterialTheme.colorScheme.error, onDeleteAll)
        }
    }
}

/** For example "3 entries and 1 whole session". */
private fun countText(resources: Resources, what: ToDelete): String {
    val parts = listOfNotNull(
        what.entries.takeIf { it > 0 }?.let { resources.count(R.plurals.entry_count, it) }, what.sessions.size.takeIf { it > 0 }?.let { resources.count(R.plurals.whole_session_count, it) }
    )
    return if (parts.size == 2) resources.getString(R.string.both_of, parts[0], parts[1]) else parts.joinToString()
}

/** Asks what to export and where to, shows the progress and says how it went. */
@Composable
private fun ExportFlow(viewModel: SnoreViewModel, chosen: Lazy<HistoryExport>, isOpen: Boolean, onClose: () -> Unit) {
    val export by chosen
    val context = LocalContext.current
    val isExporting by viewModel.exportInProgress.collectAsState()
    val progress by viewModel.exportProgressText.collectAsState()
    val summary by viewModel.exportSummary.collectAsState()

    val chooseTable = rememberFilePicker(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) viewModel.exportCsv(export, uri) { saved ->
            Toast.makeText(context, context.getString(if (saved) R.string.table_saved else R.string.table_not_saved), Toast.LENGTH_SHORT).show()
        }
    }
    val chooseZip = rememberFilePicker(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportZipBundle(export, uri, includeTables = true)
    }
    val chooseZipOfRecordings = rememberFilePicker(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportZipBundle(export, uri, includeTables = false)
    }

    if (isOpen) {
        ExportDialog(
            export = export,
            onChoose = { kind ->
                onClose()
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                when (kind) {
                    ExportKind.EVERYTHING -> chooseZip("SnoreDetector_Export_$date.zip")
                    ExportKind.RECORDINGS -> chooseZipOfRecordings("SnoreDetector_Audio_$date.zip")
                    ExportKind.TABLE -> chooseTable("SnoreDetector_History_$date.csv")
                    ExportKind.SHARE_TABLE -> viewModel.shareTable(export) { intent ->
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
