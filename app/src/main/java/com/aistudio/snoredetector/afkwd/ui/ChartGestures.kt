package com.aistudio.snoredetector.afkwd.ui

import android.os.SystemClock
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// What fingers do with the charts of a night. They all show the time from left to right, so they are all
// used in the same way. Up and down still scrolls the page.

/** Moves the charts, and lets them go along with the line while it plays. Whoever looks at something else is left alone. */
@Stable
class ChartWindow(val visible: VisiblePart, val line: PlayLine) {
    private var follows by mutableStateOf(true)

    fun change(action: VisiblePart.() -> Unit) {
        visible.action()
        follows = line.place?.let { it in visible.window } == true
    }

    fun showLine() = change { line.place?.let(::center) }

    suspend fun follow() = coroutineScope {
        launch { snapshotFlow { line.isPlaying }.collect { if (it) follows = true } }
        snapshotFlow { line.place.takeIf { line.isPlaying && follows } }.collect { at ->
            if (at != null && at !in visible.window) visible.move(at - visible.window.first - visible.window.length / 10)
        }
    }
}

@Composable
fun rememberChartWindow(visible: VisiblePart, line: PlayLine): ChartWindow {
    val window = remember(visible, line) { ChartWindow(visible, line) }
    LaunchedEffect(window) { window.follow() }
    return window
}

/**
 * One finger moves the line, or the window if that is zoomed and the finger is not at the line. Two
 * fingers zoom.
 * @param inset the space at the left that does not belong to the time
 */
@Composable
fun Modifier.movesChart(charts: ChartWindow, inset: Int = chartInset()): Modifier = this
    .movesWindow(charts.visible, inset.toFloat(), onMove = { charts.change { move(it) } })
    .movesPlayLine(charts.line, charts.visible.window, inset.toFloat(), onlyAtLine = !charts.visible.isAll)
    .zoomsWindow(charts.visible, inset.toFloat()) { factor, at, by -> charts.change { zoom(factor, at); move(by) } }
    .movesBorders(charts, inset.toFloat())

/** One finger moves the charts sideways, and they glide on when it lets go. Up and down still scrolls the page. */
@Composable
private fun Modifier.movesWindow(visible: VisiblePart, inset: Float, onMove: (Long) -> Unit): Modifier {
    val move by rememberUpdatedState(onMove)
    var width by remember { mutableIntStateOf(0) }
    val state = rememberScrollableState { delta ->
        val before = visible.window.first
        move(-TimeScale(visible.window, inset, width.toFloat()).millisIn(delta))
        if (visible.window.first == before) 0f else delta
    }
    return onSizeChanged { width = it.width }.scrollable(state, Orientation.Horizontal, enabled = !visible.isAll)
}

/** Two fingers zoom and move the charts at the same time. */
@Composable
private fun Modifier.zoomsWindow(visible: VisiblePart, inset: Float, onZoom: (factor: Float, at: Long, by: Long) -> Unit): Modifier {
    val zoom by rememberUpdatedState(onZoom)
    return pointerInput(visible, inset) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } < 2) continue
                val scale = TimeScale(visible.window, inset, size.width.toFloat())
                val factor = event.calculateZoom()
                zoom(factor, scale.millis(event.calculateCentroid(useCurrent = false).x), (-scale.millisIn(event.calculatePan().x) / factor).toLong())
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * Dragging sideways on a chart moves the line.
 * @param onlyAtLine whether the finger has to start at the line, for a chart that is moved everywhere else
 */
@Composable
private fun Modifier.movesPlayLine(line: PlayLine, window: LongRange, inset: Float, onlyAtLine: Boolean): Modifier {
    val currentLine by rememberUpdatedState(line)
    val currentWindow by rememberUpdatedState(window)
    val needsLine by rememberUpdatedState(onlyAtLine)
    return pointerInput(inset) {
        fun scale() = TimeScale(currentWindow, inset, size.width.toFloat())
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val distance = currentLine.place?.let { abs(scale().x(it) - down.position.x) }
            if (needsLine && (distance == null || distance > 1.5f * REACH.toPx())) return@awaitEachGesture
            var at = scale().millis(down.position.x)
            fun follow(change: PointerInputChange) {
                change.consume()
                at = scale().millis(change.position.x)
                currentLine.drag(at)
            }
            val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> follow(change) } ?: return@awaitEachGesture
            horizontalDrag(drag.id, ::follow)
            currentLine.release(at, scale().millisIn(REACH.toPx()))
        }
    }
}

/** Dragging a border of the marked part moves it. Close to the play line, it stops there, so that a part can begin with what was just heard. */
@Composable
private fun Modifier.movesBorders(charts: ChartWindow, inset: Float): Modifier = pointerInput(charts, inset) {
    fun scale() = TimeScale(charts.visible.window, inset, size.width.toFloat())
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val marked = charts.visible.marked ?: return@awaitEachGesture
        val border = Border.entries.minBy { abs(scale().x(it.of(marked)) - down.position.x) }
        // Whoever takes hold of it at its side moves it from there
        val held = scale().x(border.of(marked)) - down.position.x
        if (abs(held) > REACH.toPx()) return@awaitEachGesture
        fun move(change: PointerInputChange) {
            change.consume()
            val at = scale().millis(change.position.x + held)
            val line = charts.line.place
            charts.visible.moveBorder(border, if (line != null && abs(scale().x(line) - scale().x(at)) < SNAP.toPx()) line else at)
        }
        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> move(change) } ?: return@awaitEachGesture
        horizontalDrag(drag.id, ::move)
    }
}

private val SNAP = 6.dp

/**
 * Notices the second of two taps at the same place. The first one has its effect at once, instead of
 * waiting whether there will be another.
 */
@Composable
fun rememberDoubleTap(): (Offset, () -> Unit) -> Unit {
    val viewConfiguration = LocalViewConfiguration.current
    val reach = with(LocalDensity.current) { REACH.toPx() }
    return remember(viewConfiguration, reach) {
        var last: Pair<Long, Offset>? = null
        { at: Offset, onSecond: () -> Unit ->
            val now = SystemClock.uptimeMillis()
            val isSecond = last?.let { (time, place) -> now - time < viewConfiguration.doubleTapTimeoutMillis && (place - at).getDistance() < reach } == true
            last = if (isSecond) null else now to at
            if (isSecond) onSecond()
        }
    }
}
