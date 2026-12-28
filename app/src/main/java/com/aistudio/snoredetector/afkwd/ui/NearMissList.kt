@file:OptIn(ExperimentalLayoutApi::class)

package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.data.NearMiss
import com.aistudio.snoredetector.afkwd.data.NearMissLabel
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SoundValues
import com.aistudio.snoredetector.afkwd.dsp.ThresholdTuner
import com.aistudio.snoredetector.afkwd.dsp.TuningSuggestion
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
                        "Mark $missing more as \"Snore\" to get suggested settings."
                    } else {
                        "Other settings would not separate your marked sounds better than the current ones."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = if (isEnabled) "Nothing here yet. Near misses appear after the next session." else "No near misses are saved.",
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
    PlainCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Save near misses",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = isEnabled,
                onCheckedChange = onEnabledChange,
                modifier = Modifier.testTag("save_near_misses_switch")
            )
        }
        Text(
            text = "Keeps sounds that came close to counting as a snore. Listen to them, mark which ones were snores, and the app suggests settings that fit your bedroom. The recordings can include speech. They stay on this phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SuggestionCard(suggestion: TuningSuggestion, current: DetectionConfig, onApply: () -> Unit) {
    PlainCard(highlighted = true) {
        Text("Suggested settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        for (criterion in Criterion.entries) {
            val old = current.threshold(criterion)
            val new = suggestion.config.threshold(criterion)
            if (new != old) LabelValueRow(criterion.title, "${criterion.format(old)} → ${criterion.format(new)}")
        }
        Text(
            text = "Counts ${suggestion.snoresFound} of the ${suggestion.snores} sounds you marked as snores" +
                (if (suggestion.others > 0) " and ${suggestion.othersFound} of the ${suggestion.others} others" else "") + ".",
            style = MaterialTheme.typography.bodySmall
        )
        Button(onClick = onApply, modifier = Modifier.testTag("apply_suggestion_button")) { Text("Use these settings") }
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
    PlainCard(highlighted = isPlaying) {
        Text(date, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(
            text = listOfNotNull(
                String.format(Locale.getDefault(), "%.1f s", nearMiss.durationSeconds),
                nearMiss.aboveRoomDb?.let { Criterion.LOUDNESS.format(it) },
                nearMiss.likeness?.let { "like a snore: ${Criterion.LIKENESS.format(it)}" },
                nearMiss.repeats?.let { Criterion.REPEATS.format(it.toFloat()) }
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        nearMiss.reason?.let { name ->
            Text(
                text = Rejection.entries.first { it.name == name }.text + ".",
                style = MaterialTheme.typography.bodySmall,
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
                        contentDescription = if (isPlaying) "Stop" else "Play"
                    )
                }
            }
            FilterChip(
                selected = nearMiss.label == NearMissLabel.SNORE.name,
                onClick = { onLabel(NearMissLabel.SNORE) },
                label = { Text("Snore") },
                modifier = Modifier.testTag("mark_snore_${nearMiss.id}")
            )
            FilterChip(
                selected = nearMiss.label == NearMissLabel.NOT_SNORE.name,
                onClick = { onLabel(NearMissLabel.NOT_SNORE) },
                label = { Text("Not a snore") }
            )
            IconButton(onClick = onDelete) {
                Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete")
            }
        }
    }
}

@Composable
private fun PlainCard(highlighted: Boolean = false, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        ),
        border = BorderStroke(
            if (highlighted) 2.dp else 1.dp,
            if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

private val NearMiss.values: SoundValues?
    get() = if (aboveRoomDb == null || likeness == null || repeats == null) null else SoundValues(aboveRoomDb, likeness, repeats)
