@file:OptIn(ExperimentalLayoutApi::class)

package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.NearMiss
import com.aistudio.snoredetector.afkwd.data.NearMissLabel
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SoundValues
import com.aistudio.snoredetector.afkwd.dsp.ThresholdTuner
import com.aistudio.snoredetector.afkwd.dsp.TuningSuggestion
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loud sounds the detector rejected, for finding out whether it is too strict for this bedroom. */
@Composable
fun NearMissList(viewModel: SnoreViewModel, dateFormatter: SimpleDateFormat, modifier: Modifier = Modifier) {
    val nearMisses by viewModel.nearMisses.collectAsState()
    val isEnabled by viewModel.saveNearMisses.collectAsState()
    val playingId by viewModel.playingNearMissId.collectAsState()
    val config by viewModel.detection.collectAsState()

    val markedSnores = nearMisses.filter { it.label == NearMissLabel.SNORE.name }
    val suggestion by produceState<TuningSuggestion?>(null, nearMisses, config) {
        value = withContext(Dispatchers.Default) {
            ThresholdTuner.suggest(
                current = config,
                snores = markedSnores.mapNotNull { it.values },
                others = nearMisses.filter { it.label == NearMissLabel.NOT_SNORE.name }.mapNotNull { it.values }
            )
        }
    }

    LazyColumn(modifier = modifier.testTag("near_miss_list"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "near_miss_intro") {
            NearMissIntro(isEnabled, viewModel::updateSaveNearMisses)
        }
        item(key = "near_miss_suggestion") {
            val current = suggestion
            if (current != null) {
                SuggestionCard(current, config) { viewModel.updateDetection(current.config) }
            } else if (nearMisses.isNotEmpty()) {
                val missing = ThresholdTuner.MIN_MARKED_SNORES - markedSnores.size
                Text(
                    text = if (missing > 0) {
                        stringResource(R.string.mark_more, missing)
                    } else {
                        stringResource(R.string.no_better_settings)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = stringResource(if (isEnabled) R.string.no_near_misses_yet else R.string.near_misses_off),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(nearMisses, key = { it.id }) { nearMiss ->
            NearMissCard(
                nearMiss = nearMiss,
                isPlaying = playingId == nearMiss.id,
                date = dateFormatter.format(Date(nearMiss.timestamp)),
                onPlay = { viewModel.toggleNearMissPlayback(nearMiss) },
                onLabel = { label -> viewModel.labelNearMiss(nearMiss, label.takeIf { it.name != nearMiss.label }) },
                onDelete = { viewModel.deleteNearMiss(nearMiss) }
            )
        }
    }
}

@Composable
private fun NearMissIntro(isEnabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    SettingCard("near_miss_intro") {
        SwitchRow(
            title = stringResource(R.string.save_near_misses),
            text = stringResource(R.string.near_misses_text),
            checked = isEnabled,
            onCheckedChange = onEnabledChange,
            testTag = "save_near_misses_switch"
        )
    }
}

@Composable
private fun SuggestionCard(suggestion: TuningSuggestion, current: DetectionConfig, onApply: () -> Unit) {
    SettingCard("near_miss_suggestion_card", isHighlighted = true) {
        val resources = currentResources()
        SettingTitle(stringResource(R.string.suggested_settings))
        for (criterion in Criterion.entries) {
            val old = current.threshold(criterion)
            val new = suggestion.config.threshold(criterion)
            if (new != old) LabelValueRow(stringResource(criterion.title), "${criterion.format(resources, old)} → ${criterion.format(resources, new)}")
        }
        Text(suggestion.effect(resources), fontSize = 13.sp)
        Button(onClick = onApply, modifier = Modifier.testTag("apply_suggestion_button")) { Text(stringResource(R.string.use_these_settings)) }
    }
}

@Composable
private fun NearMissCard(
    nearMiss: NearMiss,
    isPlaying: Boolean,
    date: String,
    onPlay: () -> Unit,
    onLabel: (NearMissLabel) -> Unit,
    onDelete: () -> Unit
) {
    SettingCard("near_miss_${nearMiss.id}", isHighlighted = isPlaying) {
        val resources = currentResources()
        Text(date, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(
            text = listOfNotNull(
                resources.getString(R.string.seconds_decimal, nearMiss.durationSeconds),
                nearMiss.aboveRoomDb?.let { Criterion.LOUDNESS.format(resources, it) },
                nearMiss.likeness?.let { resources.getString(R.string.like_a_snore, it.toInt()) },
                nearMiss.repeats?.let { Criterion.REPETITION.format(resources, it.toFloat()) }
            ).joinToString(", "),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        nearMiss.reason?.let { name ->
            Text(
                text = stringResource(Rejection.entries.first { it.name == name }.text) + ".",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (nearMiss.audioFilePath != null) {
                IconButton(onClick = onPlay, modifier = Modifier.testTag("play_near_miss_${nearMiss.id}")) {
                    Icon(
                        imageVector = if (isPlaying) AppIcons.Stop else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.stop else R.string.play)
                    )
                }
            }
            FilterChip(
                selected = nearMiss.label == NearMissLabel.SNORE.name,
                onClick = { onLabel(NearMissLabel.SNORE) },
                label = { Text(stringResource(R.string.mark_snore)) },
                modifier = Modifier.testTag("mark_snore_${nearMiss.id}")
            )
            FilterChip(
                selected = nearMiss.label == NearMissLabel.NOT_SNORE.name,
                onClick = { onLabel(NearMissLabel.NOT_SNORE) },
                label = { Text(stringResource(R.string.mark_not_snore)) }
            )
            IconButton(onClick = onDelete) {
                Icon(imageVector = Icons.Default.Delete, contentDescription = stringResource(R.string.delete))
            }
        }
    }
}

/** For example "Finds 3 of the 4 sounds you marked as snores, and none of the others." Whole sentences, because languages order them differently. */
private fun TuningSuggestion.effect(resources: Resources): String = with(resources) {
    if (snoresFound == snores) when {
        others == 0 -> getString(R.string.finds_all, snores)
        othersFound == 0 -> getString(R.string.finds_all_no_others, snores)
        else -> getString(R.string.finds_all_some_others, snores, othersFound, others)
    } else when {
        others == 0 -> getString(R.string.finds_some, snoresFound, snores)
        othersFound == 0 -> getString(R.string.finds_some_no_others, snoresFound, snores)
        else -> getString(R.string.finds_some_some_others, snoresFound, snores, othersFound, others)
    }
}

private val NearMiss.values: SoundValues?
    get() = if (aboveRoomDb == null || likeness == null || repeats == null) null else SoundValues(aboveRoomDb, likeness, repeats)
