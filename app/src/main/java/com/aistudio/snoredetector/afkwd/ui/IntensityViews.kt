package com.aistudio.snoredetector.afkwd.ui

import android.text.format.DateFormat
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import java.util.Date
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

/** The grade as color, bars and text, so that it doesn't depend on telling colors apart. */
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
        // Only if there are pauses in it, otherwise the length says it all
        if (event.durationSeconds - event.snoringTime >= 1) {
            val time = DateFormat.getTimeFormat(LocalContext.current)
            val end = event.timestamp + (event.durationSeconds * 1000).toLong()
            LabelValueRow("With pauses", "${time.format(Date(event.timestamp))} – ${time.format(Date(end))}")
        }
        event.snoreCount?.let { LabelValueRow("Snores", it.toString()) }
        LabelValueRow("Average level", number("%.0f dB", event.maxDb))
        LabelValueRow("Loudest moment", number("%.0f dB", event.loudestDb))
        intensity?.aboveRoomDb?.let { LabelValueRow("Louder than the room by", number("%.0f dB", it)) }
        event.likeness?.let { LabelValueRow("Snore likeness", number("%.0f%%", it)) }
        if (intensity != null) {
            SettingText("The grade depends on how far the snoring rises above the room, how long it goes on, and how it compares with your other snoring of this and recent nights.")
        }
    }
}
