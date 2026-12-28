package com.aistudio.snoredetector.afkwd.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.LevelPoint
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SeriesCounter
import kotlin.math.abs

/** Everything the panels of one chart have in common. */
class ChartData(
    /** Oldest first. */
    val sounds: List<TracePoint>,
    val window: LongRange,
    val config: DetectionConfig,
    val selected: TracePoint? = null,
    /** When the app was not listening. */
    val gaps: List<LongRange> = emptyList(),
    /** Where [config] did not apply all the time: the settings in use, and when. */
    val settings: List<Pair<LongRange, DetectionConfig>> = emptyList(),
    /** Every episode from its first to its last snore. */
    val episodes: List<LongRange> = emptyList()
)

private fun TracePoint.value(criterion: Criterion): Float = when (criterion) {
    Criterion.LOUDNESS -> loudness
    Criterion.LIKENESS -> likeness
    Criterion.REPETITION -> series.toFloat()
}

/** Highest value shown. Anything above lies on the upper edge. */
private val Criterion.top: Float
    get() = when (this) {
        Criterion.LOUDNESS -> 40f
        Criterion.LIKENESS -> 100f
        Criterion.REPETITION -> SeriesCounter.LONGEST_SERIES.toFloat()
    }

/**
 * Every sound as a dot at its value, a dashed line at what the settings ask for, and the play line. From
 * close up a dot gets as long as its sound.
 */
@Composable
fun CriterionPanel(
    criterion: Criterion,
    data: ChartData,
    height: Dp,
    modifier: Modifier = Modifier,
    title: String = criterion.titleWithLimit(currentResources(), data.config.threshold(criterion)),
    line: PlayLine? = null,
    /** With the moment that was tapped twice. */
    onDoubleTap: ((Long) -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val threshold = data.config.threshold(criterion)
    val axis = rememberAxisLabels(listOf(0f, criterion.top), threshold, height)
    val description = stringResource(R.string.chart_of_every_sound, stringResource(criterion.title))
    val currentData by rememberUpdatedState(data)
    val currentLine by rememberUpdatedState(line)
    val doubleTapped by rememberUpdatedState(onDoubleTap)
    val doubleTap = rememberDoubleTap()

    Column(modifier = modifier) {
        ChartTitle(title)
        Box {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height)
                    .graphicsLayer()
                    .testTag("chart_${criterion.name.lowercase()}")
                    .semantics { contentDescription = description }
                    .then(
                        if (line == null) Modifier else Modifier.pointerInput(criterion) {
                            detectTapGestures { tap ->
                                val scale = Scale(
                                    Size(size.width.toFloat(), size.height.toFloat()), axis.width.toFloat(), currentData.window, criterion.top,
                                    margin = SNORE_DOT.toPx() / 2
                                )
                                fun distance(sound: TracePoint) = (Offset(scale.x(sound.startMillis), scale.y(sound.value(criterion))) - tap).getDistance()
                                val nearest = currentData.visible().minByOrNull(::distance)?.takeIf { distance(it) < REACH.toPx() }
                                currentLine?.tap(scale.time.millis(tap.x), nearest, scale.time.millisIn(REACH.toPx()))
                                doubleTap(tap) { doubleTapped?.invoke(scale.time.millis(tap.x)) }
                            }
                        }
                    )
            ) {
                val scale = Scale(size, axis.width.toFloat(), data.window, criterion.top, margin = SNORE_DOT.toPx() / 2)
                drawAxis(axis, scale, colors.outlineVariant)
                clipRect(left = scale.left - OTHER_DOT.toPx(), right = size.width + OTHER_DOT.toPx()) {
                    fun fill(ranges: List<LongRange>, color: Color) {
                        for (range in ranges) {
                            val from = scale.x(range.first).coerceAtLeast(scale.left)
                            val to = scale.x(range.last).coerceAtMost(scale.right)
                            if (to > from) drawRect(color, Offset(from, 0f), Size(to - from, size.height))
                        }
                    }
                    fill(data.gaps, colors.outlineVariant)
                    fill(data.episodes, colors.error.copy(alpha = 0.12f))
                    val (snores, others) = data.visible().partition { it.isSnore }
                    fun dots(sounds: List<TracePoint>, color: Color, diameter: Dp) {
                        // One dot is cheap, thousands of short lines are not
                        val (long, short) = sounds.partition { scale.x(it.endMillis) - scale.x(it.startMillis) > SNORE_DOT.toPx() / 2 }
                        drawPoints(
                            scale.positions(short, criterion), PointMode.Points, color, strokeWidth = diameter.toPx(), cap = StrokeCap.Round
                        )
                        for (sound in long) scale.y(sound.value(criterion)).let { y ->
                            drawLine(color, Offset(scale.x(sound.startMillis), y), Offset(scale.x(sound.endMillis), y), diameter.toPx(), StrokeCap.Round)
                        }
                    }
                    dots(others, colors.outline.copy(alpha = 0.6f), OTHER_DOT)
                    dots(snores, colors.surfaceVariant, SNORE_DOT + 2.dp) // a gap, so that neighbors stay apart
                    dots(snores, colors.error, SNORE_DOT)
                    for ((range, config) in data.settings.ifEmpty { listOf(data.window to data.config) }) {
                        val from = scale.x(range.first).coerceAtLeast(scale.left)
                        val to = scale.x(range.last).coerceAtMost(scale.right)
                        val y = scale.y(config.threshold(criterion))
                        if (to > from) drawLine(colors.onSurface, Offset(from, y), Offset(to, y), 1.5.dp.toPx(), pathEffect = dashes())
                    }
                    data.selected?.let { sound ->
                        drawCircle(colors.onSurface, 7.dp.toPx(), Offset(scale.x(sound.startMillis), scale.y(sound.value(criterion))), style = Stroke(2.dp.toPx()))
                    }
                }
            }
            // On its own, so that the dots don't have to be drawn again for every step of the line
            if (line != null) Canvas(Modifier.matchParentSize().graphicsLayer()) {
                val at = line.millis?.takeIf { it in data.window } ?: return@Canvas
                val x = TimeScale(data.window, axis.width.toFloat(), size.width).x(at)
                drawLine(colors.primary, Offset(x, 0f), Offset(x, size.height), LINE_WIDTH.toPx())
            }
        }
    }
}

/** The loudness while monitoring, with the dashed line it has to cross. Snores are red. */
@Composable
fun LevelPanel(levels: List<LevelPoint>, data: ChartData, height: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val top = maxOf(70f, levels.maxOfOrNull { it.db } ?: 0f)
    val axis = rememberAxisLabels(listOf(30f, 50f, 70f))
    val description = stringResource(R.string.chart_level_description)
    val limit = Criterion.LOUDNESS.formatLimit(currentResources(), data.config.minLoudness)
    Column(modifier = modifier) {
        ChartTitle(stringResource(R.string.chart_loudness_title, limit.afterColon()))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .testTag("chart_level")
                .semantics { contentDescription = description }
        ) {
            val scale = Scale(size, axis.width.toFloat(), data.window, top, bottomValue = 20f)
            drawAxis(axis, scale, colors.outlineVariant)
            if (levels.size < 2) return@Canvas
            val snores = data.sounds.filter { it.isSnore }
            clipRect(left = scale.left) {
                fun isInSnore(time: Long) = snores.any { time in it.startMillis..it.endMillis + 250 }
                val width = (scale.x(levels[1].timeMillis) - scale.x(levels[0].timeMillis)).coerceIn(1f, 6.dp.toPx())
                for (level in levels) {
                    val x = scale.x(level.timeMillis)
                    drawLine(
                        if (isInSnore(level.timeMillis)) colors.error else colors.outline,
                        Offset(x, size.height), Offset(x, minOf(scale.y(level.db), size.height - 1)), width
                    )
                }
                val needed = Path()
                levels.forEachIndexed { index, level ->
                    val y = scale.y(level.roomDb + data.config.minLoudness)
                    if (index == 0) needed.moveTo(scale.x(level.timeMillis), y) else needed.lineTo(scale.x(level.timeMillis), y)
                }
                drawPath(needed, colors.onSurface, style = Stroke(1.5.dp.toPx(), pathEffect = dashes()))
            }
        }
    }
}

/** The time axis below the panels. */
@Composable
fun TimeAxis(window: LongRange, format: (Long) -> String, ticks: ((most: Int) -> List<Long>)? = null) {
    val style = axisStyle()
    val measurer = rememberTextMeasurer()
    val gutter = rememberAxisLabels(emptyList()).width
    val widest = remember(window, style) { maxOf(measurer.measure(format(window.first), style).size.width, 1) }
    val height = with(LocalDensity.current) { measurer.measure("0", style).size.height.toDp() }
    Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
        val scale = Scale(size, gutter.toFloat(), window, 1f)
        val most = ((size.width - gutter) / (widest * 1.4f)).toInt().coerceAtLeast(1)
        for (time in ticks?.invoke(most) ?: window.ticks(most)) {
            val label = measurer.measure(format(time), style)
            val x = (scale.x(time) - label.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - label.size.width))
            drawText(label, topLeft = Offset(x, 0f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartLegend(modifier: Modifier = Modifier, hasGaps: Boolean = false, hasRecordings: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((label, color, diameter) in listOf(Triple(stringResource(R.string.legend_snore), colors.error, SNORE_DOT), Triple(stringResource(R.string.legend_other), colors.outline, OTHER_DOT))) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(SNORE_DOT)) { drawCircle(color, diameter.toPx() / 2) }
                Text(label, fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
        if (hasGaps) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(12.dp)) { drawRect(colors.outlineVariant) }
                Text(stringResource(R.string.legend_not_listening), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
        if (hasRecordings) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(16.dp, 12.dp)) {
                    drawLine(colors.primary, Offset(4.dp.toPx(), center.y), Offset(size.width - 4.dp.toPx(), center.y), RECORDED_WIDTH.toPx(), StrokeCap.Round)
                }
                Text(stringResource(R.string.legend_recorded), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * Notices the second of two taps at the same place. The first one has its effect at once, instead of
 * waiting whether there will be another.
 */
@Composable
private fun rememberDoubleTap(): (Offset, () -> Unit) -> Unit {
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

@Composable
private fun ChartTitle(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
}

private val SNORE_DOT = 7.dp
private val OTHER_DOT = 3.dp

private fun DrawScope.dashes() = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))

/** Where times and values are on the canvas. */
private class Scale(
    private val size: Size,
    val left: Float,
    window: LongRange,
    private val topValue: Float,
    private val bottomValue: Float = 0f,
    /** Room for the dots at the upper and lower edge. */
    private val margin: Float = 0f
) {
    val time = TimeScale(window, left, size.width)
    fun x(millis: Long) = time.x(millis)
    fun y(value: Float) = margin + (size.height - 2 * margin) * (1 - ((value - bottomValue) / (topValue - bottomValue)).coerceIn(0f, 1f))
    val right get() = size.width

    /** Leaves out dots that would lie on another one: a night can have thousands of sounds. */
    fun positions(sounds: List<TracePoint>, criterion: Criterion): List<Offset> {
        val columns = (size.width / CELL).toInt() + 1
        val taken = BooleanArray(columns * ((size.height / CELL).toInt() + 1))
        val positions = ArrayList<Offset>()
        for (sound in sounds) {
            val at = Offset(x(sound.startMillis), y(sound.value(criterion)))
            val cell = (at.y / CELL).toInt() * columns + (at.x / CELL).toInt().coerceIn(0, columns - 1)
            if (!taken[cell]) {
                taken[cell] = true
                positions += at
            }
        }
        return positions
    }

    private companion object {
        const val CELL = 3f
    }
}

/** Also those that began before the window, because they can reach into it. */
private fun ChartData.visible(): List<TracePoint> {
    val from = sounds.binarySearchBy(window.first - LONGEST_SOUND_MILLIS) { it.startMillis }.let { if (it < 0) -it - 1 else it }
    val to = sounds.binarySearchBy(window.last) { it.startMillis }.let { if (it < 0) -it - 1 else it + 1 }
    return sounds.subList(from, maxOf(from, to))
}

private const val LONGEST_SOUND_MILLIS = 26_000L

private class AxisLabels(val labels: List<Pair<Float, TextLayoutResult>>, val width: Int)

private fun TextMeasurer.inset(style: TextStyle) = measure("100", style.copy(fontWeight = FontWeight.Bold)).size.width + 8

/** The space that every chart leaves for the labels at its left side, in pixels. */
@Composable
fun chartInset(): Int {
    val style = axisStyle()
    val measurer = rememberTextMeasurer()
    return remember(style, LocalDensity.current) { measurer.inset(style) }
}

@Composable
private fun axisStyle(): TextStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Labels at round values and at the [threshold], which wins where [height] has no room for both. */
@Composable
private fun rememberAxisLabels(values: List<Float>, threshold: Float? = null, height: Dp = 0.dp): AxisLabels {
    val style = axisStyle()
    val measurer = rememberTextMeasurer()
    val pixels = with(LocalDensity.current) { height.toPx() }
    return remember(values, threshold, style, pixels) {
        val strong = style.copy(fontWeight = FontWeight.Bold)
        val mark = threshold?.let { measurer.measure("${it.toInt()}", strong) }
        val labels = values.filter { mark == null || abs(it - threshold) / values.last() * pixels > mark.size.height * 1.5f }
            .map { it to measurer.measure("${it.toInt()}", style) } + listOfNotNull(mark?.let { threshold to it })
        // As wide as the widest label of any panel, so that all panels share their time axis
        AxisLabels(labels, measurer.inset(style))
    }
}

private fun DrawScope.drawAxis(axis: AxisLabels, scale: Scale, grid: Color) {
    for ((value, label) in axis.labels) {
        val y = scale.y(value)
        drawLine(grid, Offset(scale.left, y), Offset(scale.right, y), 1.dp.toPx())
        drawText(label, topLeft = Offset(0f, (y - label.size.height / 2f).coerceIn(0f, maxOf(0f, size.height - label.size.height))))
    }
}
