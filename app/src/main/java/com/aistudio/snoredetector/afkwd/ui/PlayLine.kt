package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import kotlin.math.abs

/** What is closer to a finger than this was meant by it. */
val REACH: Dp = 24.dp

/** The line starts this much before a sound, so that its beginning can be heard. */
private const val LEAD_MILLIS = 250L

/**
 * The line in the charts of a night: the moment that is played, whose values are shown, and from
 * which playing goes on. There is only one in the app, so a night looks the same on the dashboard,
 * in its timeline and in the list.
 */
@Stable
class PlayLine(
    private val viewModel: SnoreViewModel,
    /** Null if nothing was recorded. */
    val sound: NightSound?,
    private val limits: LongRange,
    /** Whether the line can be put on a sound that was not recorded, to see its values. */
    private val showsValues: Boolean,
    private val position: State<Long?>,
    private val isPlayingAnything: State<Boolean>
) {
    /** Whether something put the line somewhere in this night. */
    val isSet: Boolean get() = position.value?.let { it in limits } == true
    val isPlaying: Boolean get() = isPlayingAnything.value && isSet

    /** Changes many times per second while playing, so this is for drawing and for derived state. */
    val millis: Long? get() = position.value?.takeIf { it in limits } ?: sound?.start

    fun drag(to: Long) = viewModel.dragPlayLine(to)

    fun release(at: Long, reachMillis: Long) = viewModel.movePlayLine(sound?.snap(at, reachMillis) ?: at, sound)

    /** To the sound that was tapped, or to where the finger was. */
    fun tap(at: Long, nearest: TracePoint?, reachMillis: Long) {
        val start = nearest?.timeMillis?.takeIf { showsValues || sound?.covers(it) == true }
        if (start != null) release((start - LEAD_MILLIS).coerceIn(limits), LEAD_MILLIS) else release(at, reachMillis)
    }

    /** The sound at the line: while playing, the one that can be heard. */
    fun soundIn(sounds: List<TracePoint>): TracePoint? =
        if (isSet) position.value?.let { at -> sounds.lastOrNull { it.timeMillis <= at + LEAD_MILLIS + 50 } } else null

    fun playOrPause() {
        if (isPlaying) viewModel.stopAudio() else sound?.let { viewModel.playNight(it, millis ?: it.start) }
    }

    fun skip(step: Int) {
        sound?.let { viewModel.playNeighbour(it, step) }
    }
}

@Composable
fun rememberPlayLine(viewModel: SnoreViewModel, sound: NightSound?, limits: LongRange, showsValues: Boolean): PlayLine {
    val position = viewModel.playPosition.collectAsState()
    val isPlaying = viewModel.isPlaying.collectAsState()
    return remember(viewModel, sound, limits, showsValues) { PlayLine(viewModel, sound, limits, showsValues, position, isPlaying) }
}

/**
 * Dragging sideways on a chart moves the line. With [onPan], for a chart that shows only a part of
 * the night, it moves that part instead, unless the finger starts at the line.
 */
@Composable
fun Modifier.movesPlayLine(line: PlayLine, window: LongRange, onPan: ((fraction: Float) -> Unit)? = null): Modifier {
    val inset = chartInset().toFloat()
    val currentLine by rememberUpdatedState(line)
    val currentWindow by rememberUpdatedState(window)
    val pan by rememberUpdatedState(onPan)
    return pointerInput(inset) {
        // Null while the chart is moved
        var held: Long? = null
        fun scale() = TimeScale(currentWindow, inset, size.width.toFloat())
        fun release() {
            held?.let { currentLine.release(it, scale().millisIn(REACH.toPx())) }
        }
        detectHorizontalDragGestures(
            onDragStart = { start ->
                val distance = currentLine.millis?.let { abs(scale().x(it) - start.x) }
                held = if (pan == null || (distance != null && distance < 1.5f * REACH.toPx())) scale().millis(start.x) else null
            },
            onDragEnd = ::release,
            onDragCancel = ::release
        ) { change, amount ->
            if (held == null) pan?.invoke(amount / size.width) else {
                held = scale().millis(change.position.x)
                held?.let(currentLine::drag)
            }
        }
    }
}

/**
 * Where a recording is being played, with a handle to move it. Everything that can be heard is thick.
 * Below a chart it shows the same [window] of time, and [inset] is the space that the chart leaves for
 * its labels, so that the handle is always exactly below the line.
 *
 * @param position read only while drawing, because it changes many times per second.
 * @param time for screen readers. They don't get it while playing, because they would talk into the recording.
 * @param onDrag while a finger holds the handle.
 * @param onRelease when it lets go, for a tap and for keys. Gets the time that a finger covers as well.
 */
@Composable
fun PlayTrack(
    position: () -> Long?,
    window: LongRange,
    recorded: List<LongRange>,
    time: String,
    isPlaying: Boolean,
    onDrag: (Long) -> Unit,
    onRelease: (at: Long, reachMillis: Long) -> Unit,
    modifier: Modifier = Modifier,
    inset: Int = 0,
    /** Whether the line of a chart ends here. */
    hasLine: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(R.string.play_position)
    val currentWindow by rememberUpdatedState(window)
    val drag by rememberUpdatedState(onDrag)
    val release by rememberUpdatedState(onRelease)
    var isFocused by remember { mutableStateOf(false) }
    val second by remember(position) { derivedStateOf { position()?.let { it / 1000 * 1000 } } }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .testTag("play_track")
            .semantics(mergeDescendants = true) {
                contentDescription = description
                stateDescription = if (isPlaying) "" else time
                progressBarRangeInfo = ProgressBarRangeInfo(
                    ((second ?: window.first) - window.first).toFloat().coerceIn(0f, window.length.toFloat()), 0f..window.length.toFloat().coerceAtLeast(1f)
                )
                setProgress { value ->
                    release(currentWindow.first + value.toLong(), 0)
                    true
                }
            }
            .onKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -KEY_STEP_MILLIS
                    Key.DirectionRight -> KEY_STEP_MILLIS
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) release((position() ?: currentWindow.first) + step, 0)
                true
            }
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .pointerInput(inset) {
                fun scale() = TimeScale(currentWindow, inset.toFloat(), size.width.toFloat())
                detectTapGestures { release(scale().millis(it.x), scale().millisIn(REACH.toPx())) }
            }
            .pointerInput(inset) {
                fun scale() = TimeScale(currentWindow, inset.toFloat(), size.width.toFloat())
                var at = 0L
                fun release() = release(at, scale().millisIn(REACH.toPx()))
                detectHorizontalDragGestures(
                    onDragStart = { at = scale().millis(it.x) },
                    onDragEnd = ::release,
                    onDragCancel = ::release
                ) { change, _ ->
                    at = scale().millis(change.position.x)
                    drag(at)
                }
            }
    ) {
        val scale = TimeScale(window, inset.toFloat(), size.width)
        val y = size.height / 2
        drawLine(colors.outlineVariant, Offset(inset.toFloat(), y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round)
        for (range in recorded) {
            if (range.last < window.first || range.first > window.last) continue
            val from = scale.x(maxOf(range.first, window.first))
            // A short episode in a long night must still be seen
            val to = maxOf(scale.x(minOf(range.last, window.last)), from + 3.dp.toPx())
            drawRoundRect(colors.primary, Offset(from, y - 4.dp.toPx()), Size(to - from, 8.dp.toPx()), CornerRadius(4.dp.toPx()))
        }
        position()?.takeIf { it in window }?.let { at ->
            val center = Offset(scale.x(at), y)
            // From the lower edge of the chart, over the space between them
            if (hasLine) drawLine(colors.primary, Offset(center.x, -12.dp.toPx()), center, LINE_WIDTH.toPx())
            if (isFocused) drawCircle(colors.primary.copy(alpha = 0.3f), 18.dp.toPx(), center)
            drawCircle(colors.surfaceVariant, 11.dp.toPx(), center)
            drawCircle(colors.primary, 9.dp.toPx(), center)
        }
    }
}

val LINE_WIDTH = 2.dp
private const val KEY_STEP_MILLIS = 5_000L

/**
 * Plays a night from below its chart: the track, the time axis in [axis], the buttons and the time
 * at which the line stands.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightPlayer(
    viewModel: SnoreViewModel,
    line: PlayLine,
    window: LongRange,
    formatTime: (Long) -> String,
    modifier: Modifier = Modifier,
    axis: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {}
) {
    val sound = line.sound
    if (sound == null) {
        axis()
        return
    }
    DisposableEffect(sound) {
        viewModel.shownNight = sound
        onDispose { if (viewModel.shownNight === sound) viewModel.shownNight = null }
    }
    // The text changes only once a second
    val second by remember(line) { derivedStateOf { line.millis?.let { it / 1000 } } }
    val isRecorded by remember(line) { derivedStateOf { line.millis?.let(sound::covers) == true } }
    val isPlaying by remember(line) { derivedStateOf { line.isPlaying } }
    val time = second?.let { formatTime(it * 1000) }.orEmpty().let { if (isRecorded) it else stringResource(R.string.not_recorded_at, it) }

    Column(modifier = modifier) {
        PlayTrack(
            position = { line.millis }, window = window, recorded = sound.ranges, time = time, isPlaying = isPlaying,
            onDrag = line::drag, onRelease = line::release, inset = chartInset(), hasLine = true
        )
        axis()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { line.skip(-1) }, modifier = Modifier.testTag("previous_episode_button")) {
                    Icon(AppIcons.Previous, contentDescription = stringResource(R.string.previous_episode))
                }
                FilledIconButton(onClick = line::playOrPause, modifier = Modifier.testTag("play_night_button")) {
                    Icon(
                        imageVector = if (isPlaying) AppIcons.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play)
                    )
                }
                IconButton(onClick = { line.skip(1) }, modifier = Modifier.testTag("next_episode_button")) {
                    Icon(AppIcons.Next, contentDescription = stringResource(R.string.next_episode))
                }
            }
            Text(
                text = time,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .testTag("play_time")
            )
            actions()
        }
    }
}
