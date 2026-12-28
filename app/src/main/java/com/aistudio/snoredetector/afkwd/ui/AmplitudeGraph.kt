package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.dsp.AmplitudePoint
import java.text.DateFormat
import java.util.Date

private const val LOWEST_DB = 20f

/** Loudness over time, snores in red. Draws one line per pixel column at most, however long the night. */
@Composable
fun AmplitudeGraph(points: List<AmplitudePoint>, modifier: Modifier = Modifier) {
    if (points.size < 2) return
    val grid = MaterialTheme.colorScheme.outlineVariant
    val quiet = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val snore = MaterialTheme.colorScheme.error
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val highest = maxOf(70f, points.maxOf { it.dbValue })

    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .testTag("amplitude_graph")
                .semantics { contentDescription = "Loudness in dB over time. Snores are red." }
        ) {
            fun y(db: Float) = size.height * (1 - ((db - LOWEST_DB) / (highest - LOWEST_DB)).coerceIn(0f, 1f))
            // The labels get their own space, so that they never lie on the curve
            val labels = (30..highest.toInt() step 20).map { it to measurer.measure("$it", labelStyle) }
            val left = labels.maxOf { (_, label) -> label.size.width } + 6.dp.toPx()
            val width = size.width - left
            for ((db, label) in labels) {
                drawLine(grid, Offset(left, y(db.toFloat())), Offset(size.width, y(db.toFloat())), 1f)
                drawText(label, topLeft = Offset(0f, (y(db.toFloat()) - label.size.height / 2f).coerceIn(0f, size.height - label.size.height)))
            }
            val columns = minOf(points.size, (width / 2).toInt())
            for (column in 0 until columns) {
                val part = points.subList(column * points.size / columns, (column + 1) * points.size / columns)
                val x = left + (column + 0.5f) * width / columns
                drawLine(
                    color = if (part.any { it.isSnore }) snore else quiet,
                    start = Offset(x, size.height),
                    end = Offset(x, minOf(y(part.maxOf { it.dbValue }), size.height - 1)),
                    strokeWidth = width / columns
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val time = DateFormat.getTimeInstance(DateFormat.SHORT)
            for (point in listOf(points.first(), points.last())) {
                Text(time.format(Date(point.timestamp)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
