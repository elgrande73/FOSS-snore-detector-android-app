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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
            purpose = "How far a sound has to stand out from the room.",
            details = "The app follows how loud your room is and compares every sound with it. So the same value fits a silent room, a room with a fan, a phone on the bedside table or one farther away.",
            config = config,
            onChange = onChange
        )
    }
    item(key = "criterion_likeness") {
        CriterionCard(
            criterion = Criterion.LIKENESS,
            purpose = "How much a single sound has to be like a snore.",
            details = "Every sound starts at 100% and loses points for what speaks against a snore:\n" +
                "• Loudness and tone jump around, as in speech or movement: up to 100\n" +
                "• A clear pitch, as in a voice or a hum: up to 60\n" +
                "• Much longer than a breath: up to 80, or much shorter: up to 40\n" +
                "• Quiet and without deep sound, as in breathing: up to 60",
            config = config,
            onChange = onChange
        )
    }
    item(key = "criterion_repeats") {
        CriterionCard(
            criterion = Criterion.REPETITION,
            purpose = "How many similar sounds have to come in a row.",
            details = "Snores come back with every breath and sound alike. A cough, a creak or a word doesn't. Each sound has to start within ${SnoreDetector.NEXT_SECONDS} seconds of the one before. As soon as there are enough, all of them count, the first ones too.\n\nWith each step more, about four times fewer other sounds get through, and it takes one breath longer until snoring is noticed.",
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
            text = "A sound counts as a snore when it meets all three criteria below.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (preset in DetectionPreset.entries) {
                FilterChip(
                    selected = preset == active,
                    onClick = { onChange(preset.applyTo(config)) },
                    label = { Text(preset.label) },
                    modifier = Modifier.testTag("preset_${preset.name}")
                )
            }
        }
        Text(
            text = active?.description ?: "Your own values. Choose a preset to go back.",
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
    ThresholdCard(
        title = criterion.title,
        purpose = purpose,
        details = details,
        value = config.threshold(criterion),
        default = DetectionSettings.DEFAULTS.threshold(criterion),
        onValueChange = { onChange(config.withThreshold(criterion, it)) },
        valueRange = criterion.range,
        steps = criterion.steps,
        valueText = criterion::formatLimit,
        testTag = "criterion_${criterion.name.lowercase()}"
    )
}

/** A slider without the explanations, for trying out values. */
@Composable
fun CriterionSlider(criterion: Criterion, config: DetectionConfig, onChange: (DetectionConfig) -> Unit, testTag: String) {
    val value = config.threshold(criterion)
    val text = criterion.formatLimit(value)
    Column {
        Text(criterion.titleWithLimit(value), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Slider(
            value = value,
            onValueChange = { onChange(config.withThreshold(criterion, it)) },
            valueRange = criterion.range,
            steps = criterion.steps,
            modifier = Modifier
                .testTag(testTag)
                .semantics {
                    contentDescription = criterion.title
                    stateDescription = text
                }
        )
    }
}
