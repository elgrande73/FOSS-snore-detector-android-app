package com.aistudio.snoredetector.afkwd.ui

import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.PluralsRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Side by side with the charts there is no need to scroll between them and what they are about. */
private val WIDE = 600.dp
private val FULL_PANEL = 96.dp
private val LOWEST_PANEL = 48.dp

/**
 * A night from start to end, or the part of it in [focus]: every sound with its values for the three
 * criteria. Because these don't depend on the settings, other settings can be tried out on a night
 * that is already over.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionTimeline(viewModel: SnoreViewModel, shown: HistoryNight, history: History, focus: LongRange?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val sessions = shown.sessions
    val ids = sessions.mapNotNull { it.recorded?.id }
    val trace = loadTrace(viewModel, sessions)
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    BackHandler(onBack = onBack)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val scroll = rememberScrollState()
        val isWide = maxWidth >= WIDE
        val viewport = maxHeight
        Column(
            modifier = Modifier
                .verticalScroll(scroll)
                .padding(bottom = 16.dp)
                .testTag("session_timeline"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("timeline_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back_to_list))
                }
                Column {
                    SettingTitle(historyTitle(LocalContext.current, shown))
                    for (line in nightLines(LocalContext.current, currentResources(), shown, history.intensities, isRunning = runningId in ids).take(2)) SettingText(line)
                }
            }
            shown.summary?.let { gapNote(currentResources(), it) }?.let { SettingText(it) }
            val visible = trace?.let { rememberVisiblePart(ids, it.limits, focus) }
            if (trace?.points?.isEmpty() == true) SettingText(stringResource(R.string.no_sounds))
            if (visible != null) Timeline(viewModel, trace, shown.sound, visible, isWide, viewport, onTry = scroll::animateScrollTo)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.sound?.takeIf { it.isWholeNight }?.let { SaveButton(viewModel, it, visible) }
                // What is still being recorded would lose its session
                if (runningId !in ids) DeleteButton {
                    onBack()
                    viewModel.deleteSessions(ids)
                }
            }
        }
    }
}

/** The charts and below them the values of a sound, or the charts with a slider for each of them. */
@Composable
private fun Timeline(
    viewModel: SnoreViewModel,
    night: NightTrace,
    sound: NightSound?,
    visible: VisiblePart,
    isWide: Boolean,
    viewport: Dp,
    /** With the place of the charts on the page. */
    onTry: suspend (Int) -> Unit
) {
    val current by viewModel.detection.collectAsState()
    var tried by remember(visible) { mutableStateOf<DetectionConfig?>(null) }
    val line = rememberPlayLine(viewModel, sound, night.limits, showsValues = true, visible)
    val selected by remember(line, night) { derivedStateOf { line.soundIn(night.points) } }
    val config = tried
    var top by remember { mutableIntStateOf(0) }
    LaunchedEffect(config != null) { if (config != null) onTry(top) }
    val place = Modifier.onPlaced { top = it.positionInParent().y.roundToInt() }

    if (config != null) {
        // All three charts change with every slider, so they get what the rest leaves of the screen. Only
        // once: they must not move because the result below them needs another line
        val density = LocalDensity.current
        var fittingHeight by remember(viewport, density) { mutableStateOf<Dp?>(null) }
        val fitting = Modifier.onSizeChanged { size ->
            if (fittingHeight == null) {
                val others = with(density) { size.height.toDp() } - LOWEST_PANEL * Criterion.entries.size
                fittingHeight = ((viewport - others) / Criterion.entries.size).coerceIn(LOWEST_PANEL, FULL_PANEL)
            }
        }
        SettingCard("try_settings_card", place.then(fitting)) {
            TryOut(viewModel, line, night, visible, selected, config, current, isWide, fittingHeight ?: LOWEST_PANEL, onTry = { tried = it })
        }
        return
    }
    val charts: @Composable (Modifier) -> Unit = { modifier -> TimelineCard(viewModel, line, night, visible, night.settingsAt(visible.middle) ?: current, selected, modifier) }
    val details: @Composable () -> Unit = {
        selected?.let { SelectedSound(it, night.settingsAt(it.startMillis) ?: current) }
        SettingCard("try_settings_card") {
            SettingTitle(stringResource(R.string.try_title))
            SettingText(stringResource(R.string.try_text))
            Button(onClick = { tried = current }, modifier = Modifier.testTag("try_settings_button")) { Text(stringResource(R.string.try_button)) }
        }
    }
    if (isWide) {
        Row(place, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            charts(Modifier.weight(3f))
            Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(12.dp)) { details() }
        }
    } else {
        charts(place)
        details()
    }
}

@Composable
private fun TimelineCard(
    viewModel: SnoreViewModel,
    line: PlayLine,
    night: NightTrace,
    visible: VisiblePart,
    config: DetectionConfig,
    selected: TracePoint?,
    modifier: Modifier = Modifier
) {
    val view = rememberTimelineView(visible, line)
    val window = visible.window
    val data = ChartData(night.points, window, config, selected, night.gaps, night.settings, night.episodes)
    SettingCard("timeline_card", modifier) {
        if (visible.levels.isNotEmpty()) ZoomLevels(visible) { level ->
            view.change { if (level == null) showAll() else zoomTo(level, line.anchor ?: middle) }
        }
        Column(modifier = Modifier.movesTimeline(view), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (criterion in Criterion.entries) {
                CriterionPanel(criterion, data, FULL_PANEL, line = line, onDoubleTap = { at -> view.change { zoomToNextLevel(at) } })
            }
        }
        NightPlayer(
            viewModel, line, window, rememberTimeFormat(0),
            axis = {
                TimeAxis(window, rememberTimeFormat(window.length))
                if (!visible.isAll) NightOverview(night, visible, rememberTimeFormat(window.length), onMove = { at -> view.change { center(at) } })
            }
        ) { ShowLineButton(view) }
        ChartLegend(hasGaps = night.gaps.isNotEmpty(), hasRecordings = line.sound != null)
        if (selected == null) SettingText(stringResource(if (line.sound == null) R.string.timeline_hint_unrecorded else R.string.timeline_hint))
    }
}

@Composable
private fun ShowLineButton(view: TimelineView) {
    val isLineOutside by remember(view) { derivedStateOf { view.isLineOutside } }
    if (isLineOutside) TextButton(onClick = view::showLine, modifier = Modifier.testTag("show_line_button")) { Text(stringResource(R.string.show_line)) }
}

/**
 * What other settings would have found in this night. Every slider is right below the chart whose dashed
 * line it moves, so that its effect can be seen on any screen, however small.
 */
@Composable
fun ColumnScope.TryOut(
    viewModel: SnoreViewModel,
    line: PlayLine,
    night: NightTrace,
    visible: VisiblePart,
    selected: TracePoint?,
    tried: DetectionConfig,
    current: DetectionConfig,
    isWide: Boolean,
    panelHeight: Dp,
    /** Null to close it. */
    onTry: (DetectionConfig?) -> Unit
) {
    val view = rememberTimelineView(visible, line)
    val found = remember(night, tried) { night.with(tried) }
    val data = ChartData(found.points, visible.window, tried, selected, found.gaps, episodes = found.episodes)
    BackHandler { onTry(null) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        SettingTitle(stringResource(R.string.try_button), Modifier.weight(1f))
        IconButton(onClick = { onTry(null) }, modifier = Modifier.testTag("close_try_button")) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
        }
    }
    PresetChips(tried, onTry)
    for (criterion in Criterion.entries) {
        val chart: @Composable (Modifier) -> Unit = { place ->
            Column(place.movesTimeline(view)) {
                CriterionPanel(criterion, data, panelHeight, line = line, onDoubleTap = { at -> view.change { zoomToNextLevel(at) } })
                if (criterion == Criterion.entries.last()) TimeAxis(visible.window, rememberTimeFormat(visible.window.length))
            }
        }
        val slider: @Composable (Modifier) -> Unit = { place -> CriterionSlider(criterion, tried, onTry, "try_${criterion.name.lowercase()}", place) }
        if (isWide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            chart(Modifier.weight(3f))
            slider(Modifier.weight(2f))
        } else Column {
            chart(Modifier)
            slider(Modifier)
        }
    }
    FoundInstead(night, found, isInUse = tried == current, onUse = { viewModel.updateDetection(tried) })
    // To hear what was found in addition
    NightPlayer(viewModel, line, visible.window, rememberTimeFormat(0), hasTrack = false) { ShowLineButton(view) }
}

/** How much more or less these settings would have found, with the way to keep them. */
@Composable
private fun FoundInstead(recorded: NightTrace, found: NightTrace, isInUse: Boolean, onUse: () -> Unit) {
    val resources = currentResources()
    fun compare(@PluralsRes unit: Int, now: Int, before: Int) = resources.getString(R.string.try_result, resources.count(unit, now), before)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingText(
            compare(R.plurals.episode_count, found.episodes.size, recorded.episodes.size) + "\n" + compare(R.plurals.snore_count, found.snoreCount, recorded.snoreCount),
            modifier = Modifier
                .weight(1f)
                .testTag("try_settings_result")
        )
        Button(onClick = onUse, enabled = !isInUse, modifier = Modifier.testTag("use_tried_settings_button")) {
            Text(stringResource(if (isInUse) R.string.in_use else R.string.use_these_settings))
        }
    }
}

/** From the whole night to a minute with one tap each. Two fingers get everything in between. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZoomLevels(visible: VisiblePart, onChoose: (Long?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = visible.isAll,
            onClick = { onChoose(null) },
            label = { Text(stringResource(R.string.zoom_all)) },
            modifier = Modifier.testTag("zoom_all")
        )
        for (level in visible.levels) {
            FilterChip(
                selected = visible.window.length == level,
                onClick = { onChoose(level) },
                label = { Text(formatDuration(level / 1000.0)) },
                modifier = Modifier.testTag("zoom_${level / 60_000}")
            )
        }
    }
}

@Composable
fun rememberTimeFormat(windowMillis: Long): (Long) -> String {
    val context = LocalContext.current
    val hasSeconds = windowMillis < 6 * 60_000L
    return remember(context, hasSeconds) {
        val hours = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), if (hasSeconds) hours + "s" else hours), Locale.getDefault());
        { time: Long -> format.format(Date(time)) }
    }
}

@Composable
private fun SelectedSound(sound: TracePoint, used: DetectionConfig) {
    val time = rememberTimeFormat(0)
    SoundCard(
        title = stringResource(R.string.sound_title, time(sound.startMillis), sound.seconds),
        sound = sound,
        config = used,
        verdict = when {
            sound.rejection != null -> stringResource(R.string.not_counted_because, stringResource(sound.rejection.text).afterColon())
            sound.series < used.minSeries -> stringResource(R.string.counted_in_episode)
            else -> stringResource(R.string.counted_as_snore)
        },
        testTag = "selected_sound_card"
    )
}

/** Saves what the charts show, as far as it was recorded: a whole night, or a part that is short enough to share. */
@Composable
private fun SaveButton(viewModel: SnoreViewModel, sound: NightSound, visible: VisiblePart?) {
    val context = LocalContext.current
    val isExporting by viewModel.exportInProgress.collectAsState()
    var range by rememberSaveable { mutableStateOf<List<Long>?>(null) }
    val launcher = rememberLauncherForActivityResult(CreateRecording()) { uri ->
        val (from, until) = range ?: return@rememberLauncherForActivityResult
        if (uri != null) viewModel.exportNight(sound, from..until, uri) { isSaved ->
            Toast.makeText(context, if (isSaved) R.string.recording_saved else R.string.recording_not_saved, Toast.LENGTH_SHORT).show()
        }
        range = null
    }
    val whole = sound.nightParts.first().startMillis..sound.nightParts.last().endMillis
    val shown = visible?.takeIf { !it.isAll }?.window ?: whole
    TextButton(
        onClick = {
            range = listOf(shown.first, shown.last)
            launcher.launch(AudioExportManager.nightFileName(sound.nightParts, shown))
        },
        enabled = !isExporting && shown.first < whole.last && shown.last > whole.first,
        modifier = Modifier.testTag("save_night_button")
    ) { Text(stringResource(if (shown == whole) R.string.save_recording else R.string.save_visible_part)) }
    if (isExporting) ExportProgressDialog(stringResource(R.string.writing_files))
}

@Composable
private fun DeleteButton(onDelete: () -> Unit) {
    var asks by remember { mutableStateOf(false) }
    TextButton(onClick = { asks = true }, modifier = Modifier.testTag("delete_night_button")) {
        Text(stringResource(R.string.delete_night), color = MaterialTheme.colorScheme.error)
    }
    if (asks) ConfirmDeleteDialog(
        title = stringResource(R.string.delete_night_question),
        text = stringResource(R.string.delete_night_text),
        onConfirm = onDelete,
        onDismiss = { asks = false }
    )
}
