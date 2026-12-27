package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import com.aistudio.snoredetector.afkwd.data.loudestDb
import java.util.Locale

/** Dark on light or light on dark, both with enough contrast to read the text on them. */
@Composable
fun IntensityGrade.color(): Color {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (this) {
        IntensityGrade.LIGHT -> if (isDark) Color(0xFF81C995) else Color(0xFF1B6E3A)
        IntensityGrade.MODERATE -> if (isDark) Color(0xFFFDD663) else Color(0xFFF5B800)
        IntensityGrade.STRONG -> if (isDark) Color(0xFFFFA657) else Color(0xFFC2410C)
        IntensityGrade.VERY_STRONG -> if (isDark) Color(0xFFFF8A80) else Color(0xFF9B0F1C)
    }
}

/** The grade as colour, bars and text, so that it doesn't depend on telling colours apart. */
@Composable
fun IntensityBadge(grade: IntensityGrade, modifier: Modifier = Modifier) {
    val color = grade.color()
    val onColor = if (color.luminance() < 0.4f) Color.White else Color(0xFF1D1B20)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .clearAndSetSemantics {
                contentDescription = "Intensity: ${grade.label}, ${grade.ordinal + 1} of ${IntensityGrade.entries.size}"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IntensityGrade.entries.forEach {
                Box(
                    Modifier
                        .width(3.dp)
                        .height((4 + 3 * it.ordinal).dp)
                        .background(if (it <= grade) onColor else onColor.copy(alpha = 0.35f))
                )
            }
        }
        Text(text = grade.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onColor)
    }
}

/** The numbers behind an event, for whoever wants them. */
@Composable
fun SnoreEventDetails(event: SnoreEvent, intensity: SnoreIntensity?, modifier: Modifier = Modifier) {
    fun number(pattern: String, value: Float) = String.format(Locale.getDefault(), pattern, value)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        intensity?.aboveRoomDb?.let { LabelValueRow("Louder than the room by", number("%.0f dB", it)) }
        LabelValueRow("Average level", number("%.0f dB", event.maxDb))
        LabelValueRow("Loudest moment", number("%.0f dB", event.loudestDb))
        LabelValueRow("Pitch (zero-crossing rate, lower is deeper)", number("%.3f", event.meanZcr))
        LabelValueRow("Energy in the snoring range", number("%.4f", event.meanBandEnergy))
        LabelValueRow("Share of deep sound", number("%.0f%%", event.meanLowFreqRatio * 100))
        if (intensity != null) {
            Text(
                text = "The grade depends on how far the snore rises above the room, how long it lasts, and how it compares with your other snores of this and recent nights.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
