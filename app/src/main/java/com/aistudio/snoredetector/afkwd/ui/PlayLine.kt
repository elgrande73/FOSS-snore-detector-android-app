package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

/** What is closer to a finger than this was meant by it. */
val REACH: Dp = 24.dp

/**
 * The line in the charts of a night: the moment that is played, and from which playing goes on. There is
 * only one in the app, so a night looks the same on the dashboard, in History and in its analysis.
 */
@Stable
class PlayLine(
    private val viewModel: SnoreViewModel,
    /** Null if nothing was recorded. */
    val sound: NightSound?,
    private val limits: LongRange,
    private val position: State<Long?>,
    private val isPlayingAnything: State<Boolean>
) {
    /** Whether something put the line somewhere in this night. */
    val hasLine: Boolean get() = position.value?.let { it in limits } == true
    val isPlaying: Boolean get() = isPlayingAnything.value && hasLine

    /**
     * Where it was put, or at first the first snoring. Null if nothing was recorded and nobody put it
     * anywhere. Changes many times per second while playing, so this is for drawing and for derived state.
     */
    val place: Long? get() = position.value?.takeIf { it in limits } ?: sound?.start

    fun drag(to: Long) = viewModel.dragPlayLine(to)

    /** @param reachMillis the time that a finger covers */
    fun release(at: Long, reachMillis: Long) = viewModel.movePlayLine(sound?.snap(at, reachMillis) ?: at, sound)
}

@Composable
fun rememberPlayLine(viewModel: SnoreViewModel, sound: NightSound?, limits: LongRange): PlayLine {
    val position = viewModel.playPosition.collectAsState()
    val isPlaying = viewModel.isPlaying.collectAsState()
    return remember(viewModel, sound, limits) { PlayLine(viewModel, sound, limits, position, isPlaying) }
}

/**
 * Where a recording in the list is being played, with a handle to move it.
 *
 * @param position read only while drawing, because it changes many times per second.
 * @param time for screen readers. They don't get it while playing, because they would talk into the recording.
 * @param onDrag while a finger holds the handle.
 * @param onRelease when it lets go, for a tap and for keys.
 */
@Composable
fun PlayTrack(
    position: () -> Long?,
    range: LongRange,
    time: String,
    isPlaying: Boolean,
    onDrag: (Long) -> Unit,
    onRelease: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(R.string.play_position)
    val current by rememberUpdatedState(range)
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
                    ((second ?: range.first) - range.first).toFloat().coerceIn(0f, range.length.toFloat()), 0f..range.length.toFloat().coerceAtLeast(1f)
                )
                setProgress { value ->
                    release(current.first + value.toLong())
                    true
                }
            }
            .onKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -KEY_STEP_MILLIS
                    Key.DirectionRight -> KEY_STEP_MILLIS
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) release((position() ?: current.first) + step)
                true
            }
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .pointerInput(Unit) {
                fun millis(x: Float) = TimeScale(current, 0f, size.width.toFloat()).millis(x)
                detectTapGestures { release(millis(it.x)) }
            }
            .pointerInput(Unit) {
                fun millis(x: Float) = TimeScale(current, 0f, size.width.toFloat()).millis(x)
                var at = 0L
                detectHorizontalDragGestures(onDragStart = { at = millis(it.x) }, onDragEnd = { release(at) }, onDragCancel = { release(at) }) { change, _ ->
                    at = millis(change.position.x)
                    drag(at)
                }
            }
    ) {
        val y = size.height / 2
        drawLine(colors.primary, Offset(0f, y), Offset(size.width, y), 4.dp.toPx(), StrokeCap.Round)
        position()?.takeIf { it in range }?.let { at ->
            val center = Offset(TimeScale(range, 0f, size.width).x(at), y)
            if (isFocused) drawCircle(colors.primary.copy(alpha = 0.3f), 18.dp.toPx(), center)
            drawCircle(colors.surfaceVariant, 10.dp.toPx(), center)
            drawCircle(colors.primary, 8.dp.toPx(), center)
        }
    }
}

val LINE_WIDTH = 2.dp
private const val KEY_STEP_MILLIS = 5_000L
