package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SnoreDetector
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.DetectionSettings

/** The whole detection setup: a preset for most people, and one slider for each criterion. */
fun LazyListScope.detectionCriteria(config: DetectionConfig, onChange: (DetectionConfig) -> Unit) {
    item(key = "detection_presets") { PresetPicker(config, onChange) }
    item(key = "criterion_loudness") {
        CriterionCard(
            criterion = Criterion.LOUDNESS,
            purpose = stringResource(R.string.loudness_purpose),
            details = stringResource(R.string.loudness_details),
            config = config,
            onChange = onChange
        )
    }
    item(key = "criterion_likeness") {
        CriterionCard(
            criterion = Criterion.LIKENESS,
            purpose = stringResource(R.string.likeness_purpose),
            details = stringResource(R.string.likeness_details),
            config = config,
            onChange = onChange
        )
    }
    item(key = "criterion_repeats") {
        CriterionCard(
            criterion = Criterion.REPETITION,
            purpose = stringResource(R.string.repetition_purpose),
            details = stringResource(R.string.repetition_details, SnoreDetector.NEXT_SECONDS),
            config = config,
            onChange = onChange
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetPicker(config: DetectionConfig, onChange: (DetectionConfig) -> Unit) {
    val active = DetectionPreset.of(config)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.criteria_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (preset in DetectionPreset.entries) {
                FilterChip(
                    selected = preset == active,
                    onClick = { onChange(preset.applyTo(config)) },
                    label = { Text(stringResource(preset.label)) },
                    modifier = Modifier.testTag("preset_${preset.name}")
                )
            }
        }
        Text(
            text = stringResource(active?.description ?: R.string.own_values_text),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("preset_description")
        )
    }
}

@Composable
private fun CriterionCard(
    criterion: Criterion,
    purpose: String,
    details: String,
    config: DetectionConfig,
    onChange: (DetectionConfig) -> Unit
) {
    val resources = currentResources()
    ThresholdCard(
        title = stringResource(criterion.title),
        purpose = purpose,
        details = details,
        value = config.threshold(criterion),
        default = DetectionSettings.DEFAULTS.threshold(criterion),
        onValueChange = { onChange(config.withThreshold(criterion, it)) },
        valueRange = criterion.range,
        steps = criterion.steps,
        valueText = { criterion.formatLimit(resources, it) },
        testTag = "criterion_${criterion.name.lowercase()}"
    )
}

/** A slider without the explanations, for trying out values. */
@Composable
fun CriterionSlider(criterion: Criterion, config: DetectionConfig, onChange: (DetectionConfig) -> Unit, testTag: String) {
    val value = config.threshold(criterion)
    val resources = currentResources()
    val title = stringResource(criterion.title)
    val text = criterion.formatLimit(resources, value)
    Column {
        Text(criterion.titleWithLimit(resources, value), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Slider(
            value = value,
            onValueChange = { onChange(config.withThreshold(criterion, it)) },
            valueRange = criterion.range,
            steps = criterion.steps,
            modifier = Modifier
                .testTag(testTag)
                .semantics {
                    contentDescription = title
                    stateDescription = text
                }
        )
    }
}
