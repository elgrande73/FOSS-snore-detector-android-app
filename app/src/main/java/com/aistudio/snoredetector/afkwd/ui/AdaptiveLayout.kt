package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Lines longer than this are tiring to read, so wide screens leave the rest empty. */
val MAX_CONTENT_WIDTH: Dp = 720.dp

/** Whether two cards side by side would be too narrow for the current font size. */
@Composable
fun isNarrowForText(): Boolean =
    LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 330f

/**
 * A size for text inside a shape that can't grow, such as the decibel dial. It follows the user's
 * font size up to [maxScale] times the normal size.
 */
@Composable
fun cappedSp(size: Float, maxScale: Float): TextUnit = with(LocalDensity.current) {
    // Through dp, because Android does not scale all sp sizes by the same amount
    minOf(size.sp.toDp(), (size * maxScale).dp).toSp()
}

/** A label with its value at the far end, or below it when both don't fit on one line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabelValueRow(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
    }
}
