package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.dsp.BREATH_SECONDS
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.viewmodel.EarController

/**
 * The whole detection setup: who listens and a preset for most people, and below "Fine-tuning" everything else. See "What
 * is shown first" in CONCEPT.md.
 *
 * @param roomDb how loud the room was in the last night, if that is known
 */
fun LazyListScope.detectionCriteria(ear: EarController, config: DetectionConfig, roomDb: Int?, showsFineTuning: Boolean, onShowFineTuning: (Boolean) -> Unit, onChange: (DetectionConfig) -> Unit) {
    item(key = "listener") { ListenerCard(ear, config, onChange) }
    item(key = "detection_presets") { PresetPicker(config, onChange) }
    item(key = "fine_tuning") {
        SettingsSectionHeader(stringResource(R.string.fine_tuning), fineTuningState(config), Icons.Default.Build, showsFineTuning, onToggle = { onShowFineTuning(!showsFineTuning) }, testTag = "fine_tuning")
    }
    if (!showsFineTuning) return
    item(key = "ai_alone") { AiAloneCard(ear, config, onChange) }
    item(key = "criteria_intro") { SettingText(stringResource(R.string.criteria_intro), Modifier.testTag("criteria_intro")) }
    item(key = "criterion_loudness") {
        CriterionCard(
            criterion = Criterion.LOUDNESS,
            purpose = stringResource(R.string.loudness_purpose),
            details = stringResource(R.string.loudness_details),
            config = config,
            onChange = onChange,
            meaning = { value -> roomDb?.let { stringResource(R.string.loudness_last_night, it + value.toInt()) } }
        )
    }
    item(key = "criterion_likeness") {
        CriterionCard(
            criterion = Criterion.LIKENESS,
            purpose = stringResource(R.string.likeness_purpose),
            details = when (config.listener) {
                Listener.CLASSIC -> stringResource(R.string.likeness_details)
                Listener.TOGETHER -> stringResource(R.string.likeness_together) + "\n\n" + stringResource(R.string.likeness_details)
                Listener.TRAINED_EAR -> stringResource(R.string.likeness_trained_ear)
            },
            config = config,
            onChange = onChange
        )
    }
    item(key = "criterion_repeats") {
        CriterionCard(
            criterion = Criterion.REPETITION,
            purpose = stringResource(R.string.repetition_purpose),
            details = when (config.listener) {
                Listener.CLASSIC -> stringResource(R.string.repetition_details, BREATH_SECONDS)
                Listener.TOGETHER -> stringResource(R.string.repetition_together, BREATH_SECONDS) + "\n\n" + stringResource(R.string.repetition_details, BREATH_SECONDS)
                Listener.TRAINED_EAR -> stringResource(R.string.repetition_trained_ear, BREATH_SECONDS)
            },
            config = config,
            onChange = onChange
        )
    }
    item(key = "episode_end") {
        SettingCard("episode_end") {
            SettingTitle(stringResource(R.string.episode_end))
            SettingText(stringResource(R.string.episode_end_text))
            BreakChips(config, onChange, hasTitle = false)
        }
    }
}

/** What differs from the usual below "Fine-tuning". A preset is chosen above it, so its limits are as expected. */
@Composable
private fun fineTuningState(config: DetectionConfig): String = listOfNotNull(
    if (config.listener == Listener.TRAINED_EAR) stringResource(R.string.ai_alone) else null,
    if (DetectionPreset.of(config) == null || config.maxBreak != DetectionSettings.DEFAULTS.maxBreak) stringResource(R.string.own_values) else null
).joinToString(", ").ifEmpty { stringResource(R.string.nothing_changed) }

/** After how many seconds without a snore an episode is over. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BreakChips(config: DetectionConfig, onChange: (DetectionConfig) -> Unit, hasTitle: Boolean = true) {
    Column {
        if (hasTitle) Text(stringResource(R.string.episode_over_after), fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (seconds in DetectionSettings.BREAKS) FilterChip(
                selected = seconds == config.maxBreak,
                onClick = { onChange(config.copy(maxBreak = seconds)) },
                label = { Text(stringResource(R.string.seconds, seconds)) },
                modifier = Modifier.testTag("break_$seconds")
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PresetChips(config: DetectionConfig, onChange: (DetectionConfig) -> Unit) {
    val active = DetectionPreset.of(config)
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (preset in DetectionPreset.entries) {
            FilterChip(
                selected = preset == active,
                onClick = { onChange(preset.applyTo(config)) },
                label = { Text(stringResource(preset.label)) },
                modifier = Modifier.testTag("preset_${preset.name}")
            )
        }
    }
}

@Composable
private fun PresetPicker(config: DetectionConfig, onChange: (DetectionConfig) -> Unit) {
    val active = DetectionPreset.of(config)
    SettingCard("preset_picker") {
        SettingTitle(stringResource(R.string.sensitivity))
        PresetChips(config, onChange)
        SettingText(stringResource(active?.description ?: R.string.own_values_text), Modifier.testTag("preset_description"))
    }
}

@Composable
private fun CriterionCard(
    criterion: Criterion,
    purpose: String,
    details: String,
    config: DetectionConfig,
    onChange: (DetectionConfig) -> Unit,
    meaning: @Composable (Float) -> String? = { null }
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
        testTag = "criterion_${criterion.name.lowercase()}",
        meaning = meaning
    )
}

/** A slider without words, for below the chart whose title already has the name and the value. */
@Composable
fun CriterionSlider(criterion: Criterion, config: DetectionConfig, onChange: (DetectionConfig) -> Unit, testTag: String, modifier: Modifier = Modifier) {
    val value = config.threshold(criterion)
    val title = stringResource(criterion.title)
    val text = criterion.formatLimit(currentResources(), value)
    SettingSlider(
        value = value,
        onValueChange = { onChange(config.withThreshold(criterion, it)) },
        valueRange = criterion.range,
        steps = criterion.steps,
        description = title,
        state = text,
        modifier = modifier
            .height(SLIDER_HEIGHT)
            .testTag(testTag)
    )
}

/** Low, but still easy to hit. */
private val SLIDER_HEIGHT = 40.dp
