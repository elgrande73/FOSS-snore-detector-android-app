package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.TracePoint

private val CHART_HEIGHT = 112.dp

/** One bar and the space after it. */
private val BAR_STEP = 3.dp
private val BAR_WIDTH = 2.dp
private val MIN_FRAME = 10.dp
private val STRIP_HEIGHT = 6.dp
private val STRIP_GAP = 8.dp
val GLANCE_HEIGHT = 44.dp

/** Louder sounds have the same height. */
private const val TOP_DB = 40f

/** For episodes of versions that did not note how loud the snoring was. */
private const val UNKNOWN_DB = 15f

/** How loud a night was from moment to moment, in dB above the room. Zero where nothing stood out from it. */
class NightLevels(
    /** For every column of the chart, the loudest sound in an episode. */
    val snoring: FloatArray,
    /** The loudest one outside of them. */
    val other: FloatArray
) {
    companion object {
        /**
         * @param sounds oldest first. Nothing for a night in which they were not noted.
         * @param count the number of columns that [window] is divided into
         */
        fun of(night: HistoryNight, sounds: List<TracePoint>, window: LongRange, count: Int): NightLevels {
            val levels = NightLevels(FloatArray(count), FloatArray(count))
            val column = window.length.coerceAtLeast(1).toDouble() / count
            fun raise(what: FloatArray, from: Long, until: Long, level: Float) {
                if (until < window.first || from > window.last) return
                fun at(millis: Long) = ((millis - window.first) / column).toInt().coerceIn(0, count - 1)
                for (i in at(from)..at(maxOf(from, until - 1))) what[i] = maxOf(what[i], level)
            }

            val episodes = night.events
            val isHeard = BooleanArray(episodes.size)
            var next = 0
            for (sound in sounds) {
                while (next < episodes.size && episodes[next].endMillis < sound.startMillis) next++
                val isSnoring = next < episodes.size && sound.startMillis >= episodes[next].timestamp
                if (isSnoring) isHeard[next] = true
                raise(if (isSnoring) levels.snoring else levels.other, sound.startMillis, sound.endMillis, sound.loudness)
            }
            episodes.forEachIndexed { i, episode -> if (!isHeard[i]) raise(levels.snoring, episode.timestamp, episode.endMillis, episode.aboveRoomDb ?: UNKNOWN_DB) }
            return levels
        }
    }
}

/**
 * Draws a night like the waveform of a recording, but it needs none: the height shows how loud it was,
 * and the color what it was. The strip below the bars shows exactly when, because most episodes are
 * shorter than a bar is wide.
 */
@Composable
private fun Modifier.nightPicture(night: HistoryNight, sounds: List<TracePoint>, window: LongRange, stripHeight: Dp = STRIP_HEIGHT, stripGap: Dp = STRIP_GAP): Modifier {
    val colors = MaterialTheme.colorScheme
    return drawWithCache {
        val scale = TimeScale(window, 0f, size.width)
        val step = BAR_STEP.toPx()
        val count = (size.width / step).toInt().coerceAtLeast(1)
        val levels = NightLevels.of(night, sounds, window, count)
        val barsHeight = size.height - stripHeight.toPx() - stripGap.toPx()
        val sections = night.entries.filter { it.endMillis > window.first && it.startMillis < window.last }
        fun from(entry: NightEntry) = scale.x(entry.startMillis).coerceAtLeast(0f)
        fun until(entry: NightEntry) = scale.x(entry.endMillis).coerceAtMost(size.width)
        // A bar stands for what was in its middle, and for all snoring
        val isMonitored = BooleanArray(count) { column ->
            val middle = (column + 0.5f) * step
            sections.none { it is NightEntry.NotMonitored && middle >= from(it) && middle < until(it) }
        }

        onDrawBehind {
            fun bar(column: Int, level: Float, color: Color) {
                val height = maxOf(BAR_WIDTH.toPx(), (level / TOP_DB).coerceAtMost(1f) * barsHeight)
                drawRoundRect(color, Offset(column * step, (barsHeight - height) / 2), Size(BAR_WIDTH.toPx(), height), CornerRadius(BAR_WIDTH.toPx() / 2))
            }
            for (entry in sections) if (entry is NightEntry.NotMonitored) hatch(colors.outline.copy(alpha = 0.5f), from(entry), until(entry), barsHeight)
            for (column in 0 until count) {
                val snoring = levels.snoring[column]
                // Silence is a row of dots
                if (isMonitored[column] && (levels.other[column] > 0f || snoring == 0f)) bar(column, levels.other[column], colors.outline)
                if (snoring > 0f) bar(column, snoring, colors.error)
            }
            fun section(entry: NightEntry, color: Color, shortest: Float) =
                drawRect(color, Offset(from(entry), size.height - stripHeight.toPx()), Size((until(entry) - from(entry)).coerceAtLeast(shortest), stripHeight.toPx()))
            for (entry in sections) if (entry is NightEntry.Quiet) section(entry, colors.outlineVariant, 0f)
            for (entry in sections) if (entry is NightEntry.Snoring) section(entry, colors.error, 1.5.dp.toPx())
        }
    }
}

/** All of a night, [GLANCE_HEIGHT] high. */
@Composable
fun Modifier.smallNightPicture(night: HistoryNight, sounds: List<TracePoint>): Modifier = nightPicture(night, sounds, night.range, stripHeight = 4.dp, stripGap = 5.dp)

/** Where the app did not listen: neither loud nor quiet. */
fun DrawScope.hatch(color: Color, from: Float, until: Float, height: Float) = clipRect(left = from, top = 0f, right = until, bottom = height) {
    val step = 6.dp.toPx()
    for (i in ((from - height) / step).toInt()..(until / step).toInt()) drawLine(color, Offset(i * step, height), Offset(i * step + height, 0f), 1.dp.toPx())
}

/**
 * A night from its start to its end. A tap selects what was there, dragging moves the play line, and two
 * fingers or a double tap look closer. The frame is around the section that is selected.
 *
 * @param sounds everything that was heard, oldest first
 * @param state what the selected section was, for screen readers
 */
@Composable
fun NightChart(view: NightChartState, sounds: List<TracePoint>, state: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val window = view.visible.window
    val description = stringResource(R.string.night_chart)
    val current by rememberUpdatedState(view)
    val doubleTap = rememberDoubleTap()
    var isFocused by remember { mutableStateOf(false) }
    val second by remember(view) { derivedStateOf { view.place / 1000 * 1000 } }

    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .testTag("night_chart")
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                    stateDescription = state
                    progressBarRangeInfo = ProgressBarRangeInfo((second - window.first).toFloat().coerceIn(0f, window.length.toFloat()), 0f..window.length.toFloat().coerceAtLeast(1f))
                    setProgress { value ->
                        current.moveTo(current.visible.window.first + value.toLong())
                        true
                    }
                }
                .onKeyEvent { event ->
                    val step = when (event.key) {
                        Key.DirectionLeft -> -1
                        Key.DirectionRight -> 1
                        else -> return@onKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) current.selectNeighbour(step)
                    true
                }
                .onFocusChanged { isFocused = it.isFocused }
                .focusable()
                .movesChart(view.window, inset = 0)
                .pointerInput(Unit) {
                    detectTapGestures { tap ->
                        val scale = TimeScale(current.visible.window, 0f, size.width.toFloat())
                        current.tap(scale.millis(tap.x), scale.millisIn(REACH.toPx()))
                        doubleTap(tap) { current.lookCloser(scale.millis(tap.x)) }
                    }
                }
        ) {
            Canvas(Modifier.matchParentSize().graphicsLayer().nightPicture(view.night, sounds, window)) {}
            // On its own, so that the night doesn't have to be drawn again for every step of the line
            Canvas(Modifier.matchParentSize().graphicsLayer()) {
                val scale = TimeScale(window, 0f, size.width)
                val section = view.section
                val marked = view.visible.marked
                if (marked != null) drawMarked(colors.primary, colors.onPrimary, scale.x(marked.first), scale.x(marked.last))
                else drawFrame(colors.primary, scale.x(section.startMillis), scale.x(section.endMillis), fill = if (isFocused) 0.35f else 0.12f)
                val at = view.place
                if (view.canPlay && at in window) {
                    val foot = Offset(scale.x(at), size.height - STRIP_HEIGHT.toPx() / 2)
                    drawLine(colors.primary, Offset(foot.x, 0f), foot, LINE_WIDTH.toPx())
                    drawCircle(colors.surfaceVariant, 7.dp.toPx(), foot)
                    drawCircle(colors.primary, 5.dp.toPx(), foot)
                }
            }
        }
        TimeAxis(window, rememberTimeFormat(window.length), inset = 0)
    }
}

/** A night in small, to compare it with others. The numbers next to it say the same. */
@Composable
fun NightGlance(night: HistoryNight, sounds: List<TracePoint>, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(GLANCE_HEIGHT).testTag("night_glance").graphicsLayer().smallNightPicture(night, sounds)) {}
}

/** What a color of the chart stands for. The arrows below it lead from one section to the next one of the same color. */
enum class NightColor(@param:StringRes val label: Int, @param:StringRes val previous: Int, @param:StringRes val next: Int) {
    SNORING(R.string.filter_snoring, R.string.previous_episode, R.string.next_episode),
    QUIET(R.string.section_quiet, R.string.previous_quiet, R.string.next_quiet),
    NOT_MONITORED(R.string.legend_not_listening, R.string.previous_gap, R.string.next_gap);

    companion object {
        fun of(entry: NightEntry): NightColor = when (entry) {
            is NightEntry.Snoring -> SNORING
            is NightEntry.Quiet -> QUIET
            is NightEntry.NotMonitored -> NOT_MONITORED
        }
    }
}

@Composable
fun NightSwatch(color: NightColor, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.size(12.dp)) {
        when (color) {
            NightColor.SNORING -> drawCircle(colors.error)
            NightColor.QUIET -> drawCircle(colors.outline)
            NightColor.NOT_MONITORED -> hatch(colors.outline, 0f, size.width, size.height)
        }
    }
}

/** Says what the colors are, and which of them is selected. A tap leads to the next section of that color, and the arrows go on from there. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightLegend(view: NightChartState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val known = remember(view.night) { view.night.entries.map(NightColor::of).toSet() }
    val selected by remember(view) { derivedStateOf { NightColor.of(view.section) } }
    FlowRow(modifier = modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (color in NightColor.entries) if (color in known || color != NightColor.NOT_MONITORED) Row(
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .selectable(selected == color, enabled = color in known, role = Role.RadioButton) { view.select(color) }
                .heightIn(min = 48.dp)
                .padding(vertical = 8.dp)
                .background(if (selected == color) colors.primaryContainer else Color.Transparent, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp)
                .testTag("legend_${color.name.lowercase()}")
        ) {
            NightSwatch(color)
            Text(stringResource(color.label), fontSize = 13.sp, color = if (selected == color) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
    }
}

/**
 * Around what is selected. Open where that goes on outside of the chart.
 *
 * @param from where it begins, @param until where it ends, both in pixels and maybe outside
 * @param left where the chart begins
 * @param fill how visible its background is, from 0 to 1
 */
fun DrawScope.drawFrame(color: Color, from: Float, until: Float, left: Float = 0f, fill: Float = 0f) {
    if (until < left || from > size.width) return
    // Most episodes are thinner than a line
    val widening = ((MIN_FRAME.toPx() - (until - from)) / 2).coerceAtLeast(0f)
    val edge = LINE_WIDTH.toPx() / 2
    val start = if (from < left) left - MIN_FRAME.toPx() else maxOf(from - widening, left + edge)
    val end = if (until > size.width) size.width + MIN_FRAME.toPx() else minOf(until + widening, size.width - edge)
    clipRect(left = left) {
        val corner = Offset(start, edge)
        val frame = Size(end - start, size.height - 2 * edge)
        if (fill > 0) drawRoundRect(color.copy(alpha = fill), corner, frame, CornerRadius(4.dp.toPx()))
        drawRoundRect(color, corner, frame, CornerRadius(4.dp.toPx()), style = Stroke(LINE_WIDTH.toPx()))
    }
}
