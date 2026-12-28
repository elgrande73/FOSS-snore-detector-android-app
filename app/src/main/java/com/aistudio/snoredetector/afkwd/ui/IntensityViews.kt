package com.aistudio.snoredetector.afkwd.ui

import android.text.format.DateFormat
import androidx.annotation.StringRes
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import java.util.Date
import kotlin.math.roundToInt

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

@get:StringRes
val IntensityGrade.title: Int
    get() = when (this) {
        IntensityGrade.LIGHT -> R.string.light
        IntensityGrade.MODERATE -> R.string.moderate
        IntensityGrade.STRONG -> R.string.strong
        IntensityGrade.VERY_STRONG -> R.string.very_strong
    }

/** The grade as color, bars and text, so that it doesn't depend on telling colors apart. */
@Composable
fun IntensityBadge(grade: IntensityGrade, modifier: Modifier = Modifier) {
    val color = grade.color()
    val label = stringResource(grade.title)
    val description = stringResource(R.string.intensity_description, label, grade.ordinal + 1, IntensityGrade.entries.size)
    val onColor = if (color.luminance() < 0.4f) Color.White else Color(0xFF1D1B20)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .clearAndSetSemantics {
                contentDescription = description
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
        Text(text = label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = onColor)
    }
}

/** The numbers behind an event, for whoever wants them. */
@Composable
fun SnoreEventDetails(event: SnoreEvent, intensity: SnoreIntensity?, modifier: Modifier = Modifier) {
    val resources = currentResources()
    fun decibels(value: Float) = resources.getString(R.string.decibels, value.roundToInt())
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Only if there are pauses in it, otherwise the length says it all
        if (event.durationSeconds - event.snoringTime >= 1) {
            val time = DateFormat.getTimeFormat(LocalContext.current)
            val end = event.timestamp + (event.durationSeconds * 1000).toLong()
            LabelValueRow(stringResource(R.string.with_pauses), "${time.format(Date(event.timestamp))} – ${time.format(Date(end))}")
        }
        event.snoreCount?.let { LabelValueRow(stringResource(R.string.snores), it.toString()) }
        LabelValueRow(stringResource(R.string.average_level), decibels(event.maxDb))
        LabelValueRow(stringResource(R.string.loudest_moment), decibels(event.loudestDb))
        intensity?.aboveRoomDb?.let { LabelValueRow(stringResource(R.string.louder_than_room_by), decibels(it)) }
        event.likeness?.let { LabelValueRow(stringResource(R.string.likeness), stringResource(R.string.percent, it.roundToInt())) }
        if (intensity != null) {
            SettingText(stringResource(R.string.grade_text))
        }
    }
}
