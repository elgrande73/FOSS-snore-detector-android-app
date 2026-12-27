package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Where a threshold stands compared with its default. */
fun strictnessText(value: Float, default: Float, range: ClosedFloatingPointRange<Float>, higherIsStricter: Boolean): String {
    val difference = (value - default) / (range.endInclusive - range.start) * if (higherIsStricter) 1 else -1
    return when {
        abs(difference) < 0.01f -> "Default"
        difference > 0 -> "Stricter than default"
        else -> "More sensitive than default"
    }
}

/**
 * One detection filter: what it is for, its value and a slider. Every slider works the same way,
 * right is stricter, also for a filter whose number falls while it gets stricter. The background
 * information opens inside the card: a tooltip would cover the slider and is hard to reach by touch.
 *
 * @param purpose one plain sentence that is always visible.
 * @param details what else is worth knowing, shown on request.
 * @param onActiveChange null for a filter that is always on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThresholdCard(
    title: String,
    purpose: String,
    details: String,
    value: Float,
    default: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: (Float) -> String,
    testTag: String,
    higherIsStricter: Boolean = true,
    isActive: Boolean = true,
    onActiveChange: ((Boolean) -> Unit)? = null,
    steps: Int = 0
) {
    var showsDetails by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant),
        border = BorderStroke(1.dp, colors.outline),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            val titleText = @Composable { modifier: Modifier ->
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.onSurface, modifier = modifier)
            }
            // With large fonts the title needs the whole width, so the controls move below it
            val isStacked = isNarrowForText()
            if (isStacked) titleText(Modifier)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isStacked) titleText(Modifier.weight(1f))
                IconButton(onClick = { showsDetails = !showsDetails }, modifier = Modifier.testTag("${testTag}_info")) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = if (showsDetails) "Hide information about $title" else "More about $title",
                        tint = colors.primary
                    )
                }
                if (onActiveChange != null) {
                    Switch(
                        checked = isActive,
                        onCheckedChange = onActiveChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.primary,
                            checkedTrackColor = colors.primaryContainer
                        ),
                        modifier = Modifier.semantics { contentDescription = title }
                    )
                } else {
                    Text("Always on", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.primary, maxLines = 1, softWrap = false)
                }
            }
            Text(purpose, fontSize = 12.sp, color = colors.onSurfaceVariant)

            if (showsDetails) {
                Text(
                    text = "$details\n\nDefault: ${valueText(default)}",
                    fontSize = 12.sp,
                    color = colors.onSurface,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .testTag("${testTag}_details")
                )
            }

            if (isActive) {
                val strictness = strictnessText(value, default, valueRange, higherIsStricter)
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(valueText(value), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.primary, modifier = Modifier.padding(end = 8.dp))
                    Text(strictness, fontSize = 12.sp, color = colors.onSurfaceVariant)
                }
                fun mirrored(x: Float) = if (higherIsStricter) x else valueRange.start + valueRange.endInclusive - x
                Slider(
                    value = mirrored(value.coerceIn(valueRange)),
                    onValueChange = { onValueChange(mirrored(it).coerceIn(valueRange)) },
                    valueRange = valueRange,
                    steps = steps,
                    modifier = Modifier
                        .testTag("${testTag}_slider")
                        .semantics {
                            contentDescription = "$title, right is stricter"
                            stateDescription = "${valueText(value)}, $strictness"
                        },
                    colors = SliderDefaults.colors(
                        thumbColor = colors.primary,
                        activeTrackColor = colors.primary,
                        inactiveTrackColor = colors.outline.copy(alpha = 0.3f)
                    )
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("◀ More snores, more noise", fontSize = 11.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text("Less noise, fewer snores ▶", fontSize = 11.sp, color = colors.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
