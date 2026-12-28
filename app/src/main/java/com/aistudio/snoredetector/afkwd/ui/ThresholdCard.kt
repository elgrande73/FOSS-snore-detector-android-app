package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import kotlin.math.abs

/** Where a threshold stands compared with its default. */
@StringRes
fun strictnessText(value: Float, default: Float): Int = when {
    abs(value - default) < 0.01f -> R.string.default_value
    value > default -> R.string.stricter_than_default
    else -> R.string.more_sensitive_than_default
}

/**
 * One detection criterion: what it is for, its value and a slider. Right is always stricter. The
 * background information opens inside the card: a tooltip would cover the slider and is hard to
 * reach by touch.
 *
 * @param purpose one plain sentence that is always visible.
 * @param details what else is worth knowing, shown on request.
 * @param onValueChange called when the slider is let go.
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
    steps: Int = 0
) {
    var showsDetails by rememberSaveable { mutableStateOf(false) }
    var shown by remember(value) { mutableFloatStateOf(value) }
    val colors = MaterialTheme.colorScheme

    SettingCard(testTag) {
        Column {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showsDetails = !showsDetails }, modifier = Modifier.testTag("${testTag}_info")) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = stringResource(if (showsDetails) R.string.hide_information else R.string.more_about, title),
                        tint = colors.primary
                    )
                }
            }
            Text(purpose, fontSize = 13.sp, color = colors.onSurfaceVariant)

            if (showsDetails) {
                Text(
                    text = stringResource(R.string.details_with_default, details, valueText(default)),
                    fontSize = 13.sp,
                    color = colors.onSurface,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .testTag("${testTag}_details")
                )
            }

            val strictness = stringResource(strictnessText(shown, default))
            val sliderDescription = stringResource(R.string.slider_description, title)
            val sliderState = stringResource(R.string.slider_state, valueText(shown), strictness)
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = valueText(shown),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(strictness, fontSize = 12.sp, color = colors.onSurfaceVariant)
            }
            Slider(
                value = shown.coerceIn(valueRange),
                onValueChange = { shown = it },
                onValueChangeFinished = { if (shown != value) onValueChange(shown) },
                valueRange = valueRange,
                steps = steps,
                modifier = Modifier
                    .testTag("${testTag}_slider")
                    .semantics {
                        contentDescription = sliderDescription
                        stateDescription = sliderState
                    },
                colors = SliderDefaults.colors(
                    thumbColor = colors.primary,
                    activeTrackColor = colors.primary,
                    inactiveTrackColor = colors.outline.copy(alpha = 0.3f)
                )
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.finds_more), fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.stricter), fontSize = 12.sp, color = colors.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
        }
    }
}
