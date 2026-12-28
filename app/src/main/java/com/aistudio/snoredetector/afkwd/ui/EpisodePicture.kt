package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R

/** A sound in the picture: where it is, how high it is, both from 0 to 1, and whether it is like a snore. */
private class Bar(val at: Float, val height: Float, val isSnore: Boolean = false)

private val BARS = listOf(
    Bar(0.03f, 0.25f), Bar(0.075f, 0.38f),
    Bar(0.14f, 0.74f, true), Bar(0.195f, 0.94f, true), Bar(0.25f, 0.85f, true), Bar(0.305f, 1f, true), Bar(0.36f, 0.82f, true),
    Bar(0.55f, 0.78f, true), Bar(0.605f, 0.92f, true), Bar(0.66f, 0.72f, true),
    Bar(0.74f, 0.22f), Bar(0.81f, 0.32f), Bar(0.9f, 0.58f), Bar(0.965f, 0.28f)
)

/**
 * How single sounds become an episode, as in CONCEPT.md. The numbers in the picture lead to the explanations
 * below it, which can be as long and as large as they have to be.
 */
@Composable
fun EpisodePicture() {
    val title = stringResource(R.string.picture_episode)
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    // The numbers have to fit into their circles, whatever the size of texts is
    val style = with(LocalDensity.current) { TextStyle(fontSize = 11.dp.toSp(), fontWeight = FontWeight.Bold, color = colors.onPrimary) }
    Column(Modifier.padding(top = 8.dp).testTag("episode_picture"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingTitle(title)
        Canvas(Modifier.fillMaxWidth().height(116.dp).semantics { contentDescription = title }) {
            val top = 30.dp.toPx()
            val bottom = size.height - 26.dp.toPx()
            val width = 6.dp.toPx()
            fun x(at: Float) = at * size.width
            fun span(from: Float, until: Float, isAbove: Boolean, number: Int) {
                val y = if (isAbove) top - 7.dp.toPx() else bottom + 7.dp.toPx()
                val end = 3.dp.toPx()
                for ((a, b) in listOf(Offset(x(from), y) to Offset(x(until), y), Offset(x(from), y - end) to Offset(x(from), y + end), Offset(x(until), y - end) to Offset(x(until), y + end)))
                    drawLine(colors.primary, a, b, 1.5.dp.toPx())
                number(measurer, style, number, Offset(x((from + until) / 2), y + (if (isAbove) -12 else 12).dp.toPx()), colors.primary)
            }
            drawRoundRect(colors.error.copy(alpha = 0.14f), Offset(x(0.14f) - width, top), Size(x(0.66f - 0.14f) + 2 * width, bottom - top), CornerRadius(6.dp.toPx()))
            for (bar in BARS) {
                val half = bar.height * (bottom - top - 12.dp.toPx()) / 2
                val middle = (top + bottom) / 2
                drawLine(if (bar.isSnore) colors.error else colors.outline, Offset(x(bar.at), middle - half), Offset(x(bar.at), middle + half), width, StrokeCap.Round)
            }
            span(0.14f, 0.195f, isAbove = true, 1)
            span(0.14f, 0.25f, isAbove = false, 2)
            span(0.36f, 0.55f, isAbove = true, 3)
            span(0.66f, 0.9f, isAbove = true, 4)
        }
        for ((index, text) in listOf(R.string.picture_near, R.string.picture_repeated, R.string.picture_break, R.string.picture_over).withIndex()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.padding(top = 1.dp).size(18.dp)) { number(measurer, style, index + 1, center, colors.primary) }
                Text(stringResource(text), fontSize = 14.sp, lineHeight = 20.sp, color = colors.onSurface)
            }
        }
    }
}

private fun DrawScope.number(measurer: TextMeasurer, style: TextStyle, number: Int, at: Offset, color: Color) {
    drawCircle(color, 9.dp.toPx(), at)
    val label = measurer.measure("$number", style)
    drawText(label, topLeft = at - Offset(label.size.width / 2f, label.size.height / 2f))
}
