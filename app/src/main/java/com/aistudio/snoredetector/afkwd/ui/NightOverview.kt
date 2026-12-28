package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.TracePoint

/**
 * The whole night in small, with a frame around the part that the charts show. It leads to any place
 * with one tap, however long the night was, and dragging moves the frame.
 *
 * @param sounds everything that was heard, oldest first
 * @param onMove with the moment that should be in the middle of the charts
 */
@Composable
fun NightOverview(night: HistoryNight, sounds: List<TracePoint>, visible: VisiblePart, formatTime: (Long) -> String, onMove: (Long) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val limits by rememberUpdatedState(visible.limits)
    val move by rememberUpdatedState(onMove)
    var isFocused by remember { mutableStateOf(false) }
    val description = stringResource(R.string.night_overview)
    val window = visible.window
    val state = "${formatTime(window.first)} – ${formatTime(window.last)}"

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(GLANCE_HEIGHT)
            .testTag("night_overview")
            .semantics(mergeDescendants = true) {
                contentDescription = description
                stateDescription = state
                progressBarRangeInfo = ProgressBarRangeInfo((visible.middle - limits.first).toFloat(), 0f..limits.length.toFloat().coerceAtLeast(1f))
                setProgress { value ->
                    move(limits.first + value.toLong())
                    true
                }
            }
            .onKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -visible.window.length / 4
                    Key.DirectionRight -> visible.window.length / 4
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) move(visible.middle + step)
                true
            }
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .pointerInput(visible) {
                detectTapGestures { move(TimeScale(limits, 0f, size.width.toFloat()).millis(it.x)) }
            }
            .pointerInput(visible) {
                fun at(x: Float) = TimeScale(limits, 0f, size.width.toFloat()).millis(x)
                // Whoever takes hold of the frame at its edge moves it from there
                var held = 0L
                detectHorizontalDragGestures(onDragStart = { start ->
                    held = if (at(start.x) in visible.window) at(start.x) - visible.middle else 0L
                }) { change, _ -> move(at(change.position.x) - held) }
            }
            .smallNightPicture(night, sounds)
    ) {
        if (visible.isAll) return@Canvas
        val scale = TimeScale(visible.limits, 0f, size.width)
        // Never too narrow to be seen
        val width = maxOf(scale.x(visible.window.last) - scale.x(visible.window.first), 10.dp.toPx())
        val from = (scale.x(visible.middle) - width / 2).coerceIn(0f, maxOf(0f, size.width - width))
        val frame = Offset(from, 1.dp.toPx())
        val size = Size(width, size.height - 2.dp.toPx())
        val corner = CornerRadius(4.dp.toPx())
        drawRoundRect(colors.primary.copy(alpha = if (isFocused) 0.35f else 0.15f), frame, size, corner)
        drawRoundRect(colors.primary, frame, size, corner, style = Stroke(2.dp.toPx()))
    }
}
