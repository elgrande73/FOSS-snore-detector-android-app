package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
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
import com.aistudio.snoredetector.afkwd.dsp.SnoreDetector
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
    val isSnore: (TracePoint) -> Boolean = TracePoint::isSnore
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
        Criterion.REPETITION -> SnoreDetector.LONGEST_SERIES.toFloat()
    }

/** Every sound as a dot at its value, and a dashed line at what the settings ask for. */
@Composable
fun CriterionPanel(
    criterion: Criterion,
    data: ChartData,
    height: Dp,
    modifier: Modifier = Modifier,
    title: String = criterion.titleWithLimit(currentResources(), data.config.threshold(criterion)),
    onSelect: ((TracePoint) -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val threshold = data.config.threshold(criterion)
    val axis = rememberAxisLabels(listOf(0f, criterion.top), threshold, height)
    val description = stringResource(R.string.chart_of_every_sound, stringResource(criterion.title))
    val currentData by rememberUpdatedState(data)
    val select by rememberUpdatedState(onSelect)

    Column(modifier = modifier) {
        ChartTitle(title)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .testTag("chart_${criterion.name.lowercase()}")
                .semantics { contentDescription = description }
                .then(
                    if (onSelect == null) Modifier else Modifier.pointerInput(criterion) {
                        detectTapGestures { tap ->
                            val scale = Scale(
                                Size(size.width.toFloat(), size.height.toFloat()), axis.width.toFloat(), currentData.window, criterion.top,
                                margin = SNORE_DOT.toPx() / 2
                            )
                            currentData.visible().minByOrNull { sound ->
                                (Offset(scale.x(sound.timeMillis), scale.y(sound.value(criterion))) - tap).getDistanceSquared()
                            }?.let { select?.invoke(it) }
                        }
                    }
                )
        ) {
            val scale = Scale(size, axis.width.toFloat(), data.window, criterion.top, margin = SNORE_DOT.toPx() / 2)
            drawAxis(axis, scale, colors.outlineVariant)
            clipRect(left = scale.left - OTHER_DOT.toPx(), right = size.width + OTHER_DOT.toPx()) {
                for (gap in data.gaps) {
                    val from = scale.x(gap.first).coerceAtLeast(scale.left)
                    val to = scale.x(gap.last).coerceAtMost(scale.right)
                    if (to > from) drawRect(colors.outlineVariant, Offset(from, 0f), Size(to - from, size.height))
                }
                val (snores, others) = data.visible().partition(data.isSnore)
                fun dots(sounds: List<TracePoint>, color: Color, diameter: Dp) =
                    drawPoints(
                        scale.positions(sounds, criterion), PointMode.Points, color, strokeWidth = diameter.toPx(), cap = StrokeCap.Round
                    )
                dots(others, colors.outline.copy(alpha = 0.6f), OTHER_DOT)
                dots(snores, colors.surfaceVariant, SNORE_DOT + 2.dp) // a gap, so that neighbors stay apart
                dots(snores, colors.error, SNORE_DOT)
                drawLine(
                    colors.onSurface, Offset(scale.left, scale.y(threshold)), Offset(scale.right, scale.y(threshold)),
                    1.5.dp.toPx(), pathEffect = dashes()
                )
                data.selected?.let { sound ->
                    val at = Offset(scale.x(sound.timeMillis), scale.y(sound.value(criterion)))
                    drawLine(colors.onSurface, Offset(at.x, 0f), Offset(at.x, size.height), 1.dp.toPx())
                    drawCircle(colors.onSurface, 7.dp.toPx(), at, style = Stroke(2.dp.toPx()))
                }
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
            val snores = data.sounds.filter(data.isSnore)
            clipRect(left = scale.left) {
                fun isInSnore(time: Long) = snores.any { time in it.timeMillis..it.endMillis + 250 }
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
fun ChartLegend(modifier: Modifier = Modifier, hasGaps: Boolean = false) {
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
    private val window: LongRange,
    private val topValue: Float,
    private val bottomValue: Float = 0f,
    /** Room for the dots at the upper and lower edge. */
    private val margin: Float = 0f
) {
    fun x(time: Long) = left + (time - window.first).toFloat() / window.length.coerceAtLeast(1) * (size.width - left)
    fun y(value: Float) = margin + (size.height - 2 * margin) * (1 - ((value - bottomValue) / (topValue - bottomValue)).coerceIn(0f, 1f))
    val right get() = size.width

    /** Leaves out dots that would lie on another one: a night can have thousands of sounds. */
    fun positions(sounds: List<TracePoint>, criterion: Criterion): List<Offset> {
        val columns = (size.width / CELL).toInt() + 1
        val taken = BooleanArray(columns * ((size.height / CELL).toInt() + 1))
        val positions = ArrayList<Offset>()
        for (sound in sounds) {
            val at = Offset(x(sound.timeMillis), y(sound.value(criterion)))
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

private fun ChartData.visible(): List<TracePoint> {
    val from = sounds.binarySearchBy(window.first) { it.timeMillis }.let { if (it < 0) -it - 1 else it }
    val to = sounds.binarySearchBy(window.last) { it.timeMillis }.let { if (it < 0) -it - 1 else it + 1 }
    return sounds.subList(from, maxOf(from, to))
}

private class AxisLabels(val labels: List<Pair<Float, TextLayoutResult>>, val width: Int)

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
        AxisLabels(labels, measurer.measure("100", strong).size.width + 8)
    }
}

private fun DrawScope.drawAxis(axis: AxisLabels, scale: Scale, grid: Color) {
    for ((value, label) in axis.labels) {
        val y = scale.y(value)
        drawLine(grid, Offset(scale.left, y), Offset(scale.right, y), 1.dp.toPx())
        drawText(label, topLeft = Offset(0f, (y - label.size.height / 2f).coerceIn(0f, maxOf(0f, size.height - label.size.height))))
    }
}
