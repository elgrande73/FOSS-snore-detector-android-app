package com.aistudio.snoredetector.afkwd.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.formatSessionRange
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class Loaded(val trace: Trace?)

/**
 * A session from start to end: every sound with its values for the three criteria. Because these
 * don't depend on the settings, other settings can be tried out on a night that is already over.
 */
@Composable
fun SessionTimeline(viewModel: SnoreViewModel, session: SnoreSession, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val recorded = session.recorded ?: return
    val current by viewModel.detection.collectAsState()
    // A running session is saved once a minute, and its end time changes with it
    val loaded by produceState<Loaded?>(null, recorded.id, recorded.endTime) { value = Loaded(viewModel.loadTrace(recorded.id)) }
    val used = remember(recorded) { parseDetectionSnapshot(recorded.detectionSettings) } ?: current
    var tried by remember { mutableStateOf<DetectionConfig?>(null) }
    var selected by remember { mutableStateOf<TracePoint?>(null) }
    var asksToDelete by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp)
            .testTag("session_timeline"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("timeline_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to the list")
            }
            SettingTitle(formatSessionRange(session))
        }
        val trace = loaded?.trace
        gapNote(recorded.mediaGapMinutes ?: 0.0, recorded.microphoneGapMinutes ?: 0.0)?.let { SettingText(it) }
        if (trace != null && trace.points.isNotEmpty()) {
            TimelineChart(
                trace = trace,
                limits = minOf(session.startMillis, trace.startMillis)..maxOf(session.endMillis, trace.points.last().endMillis),
                config = tried ?: used,
                selected = selected,
                isSnore = tried?.let { config -> { sound -> sound.meets(config) } } ?: TracePoint::isSnore,
                onSelect = { selected = it }
            )
            selected?.let { SelectedSound(it, used, tried, session.events, viewModel) }
            TryOut(trace, tried, current, onTry = { tried = it }, onUse = viewModel::updateDetection)
        } else if (loaded != null) {
            SettingText("Nothing stood out from the room in this session.")
        }
        TextButton(onClick = { asksToDelete = true }, modifier = Modifier.testTag("delete_session_button")) {
            Text("Delete this session", color = MaterialTheme.colorScheme.error)
        }
    }
    if (asksToDelete) {
        ConfirmDeleteDialog(
            title = "Delete this session?",
            text = "This deletes its episodes, recordings and values. It can't be undone.",
            onConfirm = {
                onBack()
                viewModel.deleteSession(recorded.id)
            },
            onDismiss = { asksToDelete = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineChart(
    trace: Trace,
    limits: LongRange,
    config: DetectionConfig,
    selected: TracePoint?,
    isSnore: (TracePoint) -> Boolean,
    onSelect: (TracePoint) -> Unit
) {
    var window by remember(trace.startMillis) { mutableStateOf(limits) }
    val gaps = remember(trace) { trace.gaps().map { it.first } }
    val data = ChartData(trace.points, window, config, selected, gaps, isSnore)
    // Around the selected sound if it is in view, so that + leads to its details
    fun zoom(factor: Float) {
        window = window.zoomed(factor, selected?.timeMillis?.takeIf { it in window } ?: ((window.first + window.last) / 2), limits)
    }

    SettingCard("timeline_card") {
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ChartLegend(Modifier.align(Alignment.CenterVertically), hasGaps = gaps.isNotEmpty())
            Row {
                IconButton(onClick = { zoom(0.5f) }, enabled = window.length < limits.length, modifier = Modifier.testTag("zoom_out_button")) {
                    Icon(AppIcons.Minus, contentDescription = "Zoom out")
                }
                IconButton(onClick = { zoom(2f) }, modifier = Modifier.testTag("zoom_in_button")) {
                    Icon(Icons.Default.Add, contentDescription = "Zoom in")
                }
            }
        }
        Column(
            modifier = Modifier.timeGestures(
                onPan = { window = window.moved((-it * window.length).toLong(), limits) },
                onZoom = { factor, at -> window = window.zoomed(factor, window.first + (at * window.length).toLong(), limits) }
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (criterion in Criterion.entries) CriterionPanel(criterion, data, height = 96.dp, onSelect = onSelect)
            TimeAxis(window, rememberTimeFormat(window.length))
        }
        if (selected == null) SettingText("Tap a sound to see its values. Zoom with + or two fingers, and drag to move through the night.")
    }
}

/** Dragging sideways moves through time, and two fingers zoom. Dragging up and down still scrolls the page. */
@Composable
private fun Modifier.timeGestures(onPan: (fraction: Float) -> Unit, onZoom: (factor: Float, at: Float) -> Unit): Modifier {
    var width by remember { mutableIntStateOf(1) }
    return this
        .onSizeChanged { width = it.width }
        .draggable(rememberDraggableState { onPan(it / width) }, Orientation.Horizontal)
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } < 2) continue
                    onZoom(event.calculateZoom(), event.calculateCentroid(useCurrent = false).x / size.width)
                    onPan(event.calculatePan().x / size.width)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
}

@Composable
private fun rememberTimeFormat(windowMillis: Long): (Long) -> String {
    val context = LocalContext.current
    val hasSeconds = windowMillis < 6 * 60_000L
    return remember(context, hasSeconds) {
        val hours = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), if (hasSeconds) hours + "s" else hours), Locale.getDefault());
        { time: Long -> format.format(Date(time)) }
    }
}

@Composable
private fun SelectedSound(sound: TracePoint, used: DetectionConfig, tried: DetectionConfig?, events: List<SnoreEvent>, viewModel: SnoreViewModel) {
    val playingId by viewModel.playingEventId.collectAsState()
    val time = rememberTimeFormat(0)
    val episode = events.firstOrNull { sound.timeMillis in it.timestamp..it.timestamp + (it.durationSeconds * 1000).toLong() }
    SoundCard(
        title = String.format(Locale.getDefault(), "%s: %.1f s", time(sound.timeMillis), sound.seconds),
        sound = sound,
        config = tried ?: used,
        verdict = when {
            tried != null -> if (sound.meets(tried)) "Would count as a snore." else "Would not count."
            sound.rejection == null -> "Counted as a snore."
            else -> "Not counted: ${sound.rejection.text.replaceFirstChar { it.lowercase() }}."
        },
        testTag = "selected_sound_card"
    ) {
        if (episode?.audioFilePath != null) {
            TextButton(onClick = { viewModel.togglePlayback(episode) }, modifier = Modifier.testTag("play_episode_button")) {
                Text(if (playingId == episode.id) "Stop" else "Play this episode")
            }
        }
    }
}

/** What other settings would have found in this session. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TryOut(
    trace: Trace,
    tried: DetectionConfig?,
    current: DetectionConfig,
    onTry: (DetectionConfig?) -> Unit,
    onUse: (DetectionConfig) -> Unit
) {
    SettingCard("try_settings_card") {
        SettingTitle("What would other settings find?")
        if (tried == null) {
            SettingText("Try them out on this session. Nothing changes until you decide to use them.")
            Button(onClick = { onTry(current) }, modifier = Modifier.testTag("try_settings_button")) { Text("Try other settings") }
            return@SettingCard
        }
        for (criterion in Criterion.entries) {
            CriterionSlider(criterion, tried, onChange = onTry, testTag = "try_${criterion.name.lowercase()}")
        }
        val recorded = remember(trace) { trace.episodes { it.isSnore } }
        val found = remember(trace, tried) { trace.episodes { it.meets(tried) } }
        SettingText(
            "With these settings: ${summary(found)}. Recorded: ${summary(recorded)}.",
            modifier = Modifier.testTag("try_settings_result")
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onUse(tried) }, enabled = tried != current, modifier = Modifier.testTag("use_tried_settings_button")) {
                Text(if (tried == current) "In use" else "Use these settings")
            }
            TextButton(onClick = { onTry(null) }) { Text("Close") }
        }
    }
}

private fun summary(episodes: List<List<TracePoint>>): String =
    if (episodes.isEmpty()) "no snoring" else "${count(episodes.size, "episode")} with ${count(episodes.sumOf { it.size }, "snore")}"
