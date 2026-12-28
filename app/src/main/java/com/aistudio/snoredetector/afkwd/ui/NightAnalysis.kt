package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.PluralsRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.HeardEpisode
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.launch

/** With less room, a slider is below its chart instead of next to it. */
private val WIDE = 600.dp
private val FULL_PANEL = 96.dp
private val LOWEST_PANEL = 48.dp

/** The line stands this much before a sound that was selected, so that its beginning can be heard. */
private const val LEAD_MILLIS = 250L

/** Without anything closer to the line, no sound is selected. */
private const val REACH_MILLIS = 5_000L

/**
 * Why a sound counted or not, and what other settings would find: every sound of a night with its values
 * for the three criteria, and below each chart the slider that moves its dashed line. The values don't
 * depend on the settings, so this works for a night that is over, and needs no recording.
 *
 * @param focus the part of the night to look at first, or null for all of it
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightAnalysis(viewModel: SnoreViewModel, night: HistoryNight, focus: LongRange?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val trace = loadTrace(viewModel, night.sessions)
    val visible = trace?.let { rememberVisiblePart(night.key, it.limits, focus) }
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    val ids = night.sessions.mapNotNull { it.recorded?.id }
    BackHandler(onBack = onBack)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val isWide = maxWidth >= WIDE
        val viewport = maxHeight
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
                .testTag("night_analysis"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("analysis_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                Column {
                    SettingTitle(stringResource(R.string.analysis))
                    SettingText(historyTitle(LocalContext.current, night) + visible?.let { ", " + shownTimes(it) }.orEmpty(), Modifier.testTag("shown_times"))
                }
            }
            if (visible != null) AnalysisCard(viewModel, night, trace, visible, isWide, viewport)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                night.sound?.takeIf { it.isWholeNight }?.let { SaveButton(viewModel, it, visible) }
                // What is still being recorded would lose its session
                if (runningId !in ids) DeleteButton {
                    onBack()
                    viewModel.deleteSessions(ids)
                }
            }
        }
    }
}

@Composable
private fun shownTimes(visible: VisiblePart): String {
    val time = rememberTimeFormat(visible.window.length)
    return "${time(visible.window.first)} – ${time(visible.window.last)}"
}

@Composable
private fun AnalysisCard(viewModel: SnoreViewModel, shown: HistoryNight, recorded: NightTrace, visible: VisiblePart, isWide: Boolean, viewport: Dp) {
    val current by viewModel.detection.collectAsState()
    // Null as long as the night is shown as it was recorded
    var triedSnapshot by rememberSaveable(shown.key) { mutableStateOf<String?>(null) }
    val tried = remember(triedSnapshot) { parseDetectionSnapshot(triedSnapshot) }
    val night = remember(recorded, tried) { tried?.let(recorded::with) ?: recorded }
    val overview = remember(shown, night, tried) { if (tried == null) shown else shown.with(night.episodes.map { it.range }) }
    // The rest of the settings has nothing to do with the criteria
    val config = (tried ?: recorded.settingsAt(visible.middle) ?: current).copy(ignoreDuringMediaPlayback = current.ignoreDuringMediaPlayback)
    val onTry = { config: DetectionConfig -> triedSnapshot = config.toSnapshot() }

    val line = rememberPlayLine(viewModel, shown.sound, recorded.limits)
    val window = rememberChartWindow(visible, line)
    val selection = remember(viewModel, night, overview, line, window) { SoundSelection(viewModel, night, overview, line, window) }
    DisposableEffect(selection) {
        viewModel.nightPlayers += selection
        onDispose { viewModel.nightPlayers -= selection }
    }
    val sound by remember(selection) { derivedStateOf { selection.sound } }
    val episode by remember(selection) { derivedStateOf { selection.episode } }
    val data = ChartData(night.points, visible.window, config, sound, night.gaps, if (tried == null) recorded.settings else emptyList(), night.episodes, episode, night.room, night.loudest)

    // The charts get what the rest leaves of the screen. Only once: they must not move because a text needs another line.
    // What people can scroll to appears after that, so that it doesn't make the charts smaller
    val density = LocalDensity.current
    var panelHeight by remember(viewport, density) { mutableStateOf<Dp?>(null) }
    val fitting = Modifier.onSizeChanged { size ->
        if (panelHeight == null) {
            val rest = with(density) { size.height.toDp() } - LOWEST_PANEL * Criterion.entries.size + HEADER
            panelHeight = ((viewport - rest) / Criterion.entries.size).coerceIn(LOWEST_PANEL, FULL_PANEL)
        }
    }

    SettingCard("analysis_card", fitting) {
        if (visible.levels.isNotEmpty()) ZoomLevels(visible) { level ->
            window.change { if (level == null) showAll() else zoomTo(level, line.place?.takeIf { it in visible.window } ?: middle) }
        }
        NightOverview(overview, night.points, visible, rememberTimeFormat(visible.window.length), onMove = { at ->
            window.change { if (isAll) levels.firstOrNull()?.let { zoomTo(it, at) } else center(at) }
        })
        for (criterion in Criterion.entries) {
            val chart: @Composable (Modifier) -> Unit = { place ->
                Column(place.movesChart(window)) {
                    CriterionPanel(
                        criterion, data, panelHeight ?: LOWEST_PANEL,
                        line = line, onTap = selection::tap, onDoubleTap = { at -> window.change { zoomToNextLevel(at) } }
                    )
                    if (criterion == Criterion.entries.last()) TimeAxis(visible.window, rememberTimeFormat(visible.window.length))
                }
            }
            val slider: @Composable (Modifier) -> Unit = { place -> CriterionSlider(criterion, config, onTry, "try_${criterion.name.lowercase()}", place) }
            if (isWide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                chart(Modifier.weight(3f))
                slider(Modifier.weight(2f))
            } else Column {
                chart(Modifier)
                slider(Modifier)
            }
        }
        val hasCharts = panelHeight != null
        SelectedSound(
            selection, sound, config,
            note = listOfNotNull(
                sound?.let { levelText(currentResources(), night.room.at(it.startMillis), it.loudness) + "." },
                episode?.takeIf { hasCharts }?.let { aboutEpisode(it, night, (tried ?: recorded.settingsAt(it.range.last) ?: config).maxBreak) }
            ).joinToString("\n").ifEmpty { null }
        )
        // Before the choices, so that whoever moves a slider sees it without scrolling
        Found(shown, overview, night, recorded, isInUse = config == current, onReset = { triedSnapshot = null }, onUse = { viewModel.updateDetection(config) })
        PresetChips(config, onTry)
        if (hasCharts) BreakChips(config, onTry)
    }
}

/** What is above the card. */
private val HEADER = 56.dp

/** The sound at the play line, and the ways to another one. */
@Stable
private class SoundSelection(
    private val viewModel: SnoreViewModel, private val night: NightTrace, private val shown: HistoryNight, val line: PlayLine, val window: ChartWindow
) : ChartSelection {
    private val sounds get() = night.points
    val hasSounds: Boolean get() = sounds.isNotEmpty()
    override val hasLine: Boolean get() = line.hasLine
    override val isPlaying: Boolean get() = line.isPlaying
    override val canPlay: Boolean get() = gap == null && line.place?.let { line.sound?.covers(it) } == true

    /** The first sound that begins after [millis]. */
    private fun after(millis: Long): Int = sounds.binarySearchBy(millis + 1) { it.startMillis }.let { if (it < 0) -it - 1 else it }

    /** The last sound that had begun at [millis]. */
    private fun begunAt(millis: Long): TracePoint? = sounds.getOrNull(after(millis + 50) - 1)

    /**
     * Set if the app did not listen where the line is. Then there is no sound to select. The times of a section
     * are whole seconds, so a sound next to it can begin just inside of it. That was heard, and comes first.
     */
    val gap: NightEntry.NotMonitored?
        get() {
            val at = (line.place?.takeIf { hasLine } ?: return null) + LEAD_MILLIS
            if (begunAt(at)?.let { at <= it.endMillis } == true) return null
            return shown.entries.firstOrNull { it is NightEntry.NotMonitored && at >= it.startMillis && at < it.endMillis } as? NightEntry.NotMonitored
        }

    /** While playing, the last one that began. Otherwise the one that is closest to the line. */
    val sound: TracePoint?
        get() {
            val at = (line.place ?: return null) + LEAD_MILLIS
            if (!hasLine || gap != null) return null
            val last = begunAt(at)
            if (line.isPlaying || last != null && at <= last.endMillis) return last
            return listOfNotNull(last, sounds.getOrNull(after(at + 50))).minByOrNull { abs(it.startMillis - at) }?.takeIf { abs(it.startMillis - at) <= REACH_MILLIS }
        }

    /** The one that the selected sound is in, or the line if there is none. */
    val episode: HeardEpisode? get() = if (!hasLine || gap != null) null else (sound?.startMillis ?: line.place?.plus(LEAD_MILLIS))?.let(night::episodeAt)

    fun select(sound: TracePoint) {
        val at = (sound.startMillis - LEAD_MILLIS).coerceIn(night.limits)
        viewModel.movePlayLine(at, line.sound)
        if (at !in window.visible.window) window.change { center(at) }
    }

    /** Selects the sound that was tapped, or puts the line where the finger was. */
    fun tap(at: Long, nearest: TracePoint?, reachMillis: Long) = if (nearest != null) select(nearest) else line.release(at, reachMillis)

    /** Counted from where the selected sound begins, not from the line before it. Otherwise the next one could be the same again. */
    private fun neighbour(step: Int): TracePoint? {
        val from = sound?.startMillis ?: line.place?.plus(LEAD_MILLIS) ?: window.visible.window.first
        return if (step > 0) sounds.getOrNull(after(from)) else sounds.getOrNull(after(from - 1) - 1)
    }

    override fun canSkip(step: Int): Boolean = neighbour(step) != null

    override fun skip(step: Int) {
        neighbour(step)?.let(::select)
    }

    override fun playOrPause() {
        if (line.isPlaying) viewModel.stopAudio() else if (canPlay) line.sound?.let { viewModel.playNight(it, line.place ?: it.start) }
    }
}

/**
 * Whether the sound at the play line counted and why, or why the app did not listen there.
 *
 * @param note how loud it was, and what there is to say about the episode it belongs to
 */
@Composable
private fun SelectedSound(selection: SoundSelection, sound: TracePoint?, config: DetectionConfig, note: String?) {
    val line = selection.line
    val time = rememberTimeFormat(0)
    val second by remember(line) { derivedStateOf { line.place?.let { it / 1000 * 1000 } } }
    val canPlay by remember(selection) { derivedStateOf { selection.canPlay } }
    val gap by remember(selection) { derivedStateOf { selection.gap } }
    val isOutside by remember(selection) { derivedStateOf { line.hasLine && line.place?.let { it in selection.window.visible.window } == false } }
    val title = if (sound != null) stringResource(R.string.sound_title, time(sound.startMillis), sound.seconds) else second?.let(time)
    val pause = gap
    SelectionBox(
        selection, "sound",
        title = if (pause != null) sectionTimes(pause) else if (title != null && !canPlay) stringResource(R.string.not_recorded_at, title) else title,
        text = when {
            pause != null -> entryText(currentResources(), pause)
            sound != null -> verdict(currentResources(), sound, config)
            else -> stringResource(if (selection.hasSounds) R.string.analysis_hint else R.string.no_sounds)
        },
        color = pause?.let(NightColor::of) ?: sound?.let { if (it.isSnore) NightColor.SNORING else NightColor.QUIET },
        arrows = R.string.previous_sound to R.string.next_sound, isProblem = pause?.isProblem == true, note = note
    ) {
        if (isOutside) SelectionAction(R.string.show_line, "show_line_button", selection.window::showLine)
    }
}

/**
 * How an episode came about: "Episode 23:31 – 23:40, 9 min 4 s: 109 snores and 5 breaks, the longest 18 s.
 * After it, no snore came for 30 s."
 */
@Composable
private fun aboutEpisode(episode: HeardEpisode, night: NightTrace, maxBreak: Int): String {
    val resources = currentResources()
    val time = rememberTimeFormat(Long.MAX_VALUE)
    val times = listOf(episode.range.first, episode.range.last).map(time).distinct().joinToString(" – ")
    val length = formatDuration((episode.range.last - episode.range.first) / 1000.0)
    // Version 1 did not note the sounds
    if (episode.snores.isEmpty()) return resources.getString(R.string.about_episode, times, length).withWholeNumbers()
    val snores = resources.count(R.plurals.snore_count, episode.snores.size)
    val longest = episode.breaks.maxOfOrNull { it.last - it.first }?.let { formatDuration(it / 1000.0) }
    val content = when (episode.breaks.size) {
        0 -> resources.getString(R.string.snores_without_break, snores)
        1 -> resources.getString(R.string.snores_and_break, snores, longest)
        else -> resources.getString(R.string.snores_and_breaks, snores, episode.breaks.size, longest)
    }
    val end = if (night.isCut(episode, maxBreak)) resources.getString(R.string.episode_cut) else resources.getString(R.string.episode_over, maxBreak)
    return "${resources.getString(R.string.about_episode_with, times, length, content)} $end".withWholeNumbers()
}

/** From the values themselves, so that it fits other settings too. */
private fun verdict(resources: Resources, sound: TracePoint, config: DetectionConfig): String {
    val reason = when {
        sound.isSnore -> return resources.getString(if (sound.series < config.minSeries) R.string.counted_in_episode else R.string.counted_as_snore)
        sound.rejection == Rejection.DELETED -> Rejection.DELETED.text
        sound.loudness < config.minLoudness -> Rejection.TOO_QUIET.text
        // Only the reason with the settings of that night is known
        sound.likeness < config.minLikeness -> sound.rejection?.takeIf { it != Rejection.TOO_QUIET && it != Rejection.NOT_REPEATED }?.text ?: R.string.unlike_a_snore
        else -> Rejection.NOT_REPEATED.text
    }
    return resources.getString(R.string.not_counted_because, resources.getString(reason).afterColon())
}

/**
 * What these settings find in the whole night, with the way to keep them.
 *
 * @param before the night as it was recorded, @param shown as these settings see it. Both are the same if nothing else was tried
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Found(before: HistoryNight, shown: HistoryNight, night: NightTrace, recorded: NightTrace, isInUse: Boolean, onReset: () -> Unit, onUse: () -> Unit) {
    val resources = currentResources()
    val isTried = night !== recorded
    /** With what it was, if that is something else. */
    fun change(now: String, was: String, before: String) = if (now == was) now else resources.getString(R.string.try_result, now, before)
    fun count(@PluralsRes unit: Int, now: Int, before: Int) = change(resources.count(unit, now), resources.count(unit, before), before.toString())
    val (time, timeBefore) = listOf(shown, before).map { formatDuration(it.snoringSeconds) }
    val lines = listOf(
        change(resources.getString(R.string.of_snoring, time), resources.getString(R.string.of_snoring, timeBefore), timeBefore),
        count(R.plurals.episode_count, night.episodes.size, recorded.episodes.size),
        count(R.plurals.snore_count, night.snoreCount, recorded.snoreCount)
    )
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            lines.joinToString("\n") { it.withWholeNumbers() },
            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .align(Alignment.CenterVertically)
                .testTag("try_settings_result")
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isTried) TextButton(onClick = onReset, modifier = Modifier.testTag("reset_tried_button")) { Text(stringResource(R.string.reset)) }
            Button(onClick = onUse, enabled = !isInUse, modifier = Modifier.testTag("use_tried_settings_button")) {
                Text(stringResource(if (isInUse) R.string.in_use else R.string.use_these_settings))
            }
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
        for (level in visible.levels) FilterChip(
            selected = visible.window.length == level,
            onClick = { onChoose(level) },
            label = { Text(formatDuration(level / 1000.0)) },
            modifier = Modifier.testTag("zoom_${level / 60_000}")
        )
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
