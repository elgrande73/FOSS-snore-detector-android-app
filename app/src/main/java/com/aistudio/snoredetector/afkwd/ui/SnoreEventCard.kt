package com.aistudio.snoredetector.afkwd.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import com.aistudio.snoredetector.afkwd.data.sound
import java.util.Date

/** A snoring episode: when, how intense and how long. The numbers and the rest open with a tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnoreEventCard(
    event: SnoreEvent,
    intensity: SnoreIntensity?,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    /** Where the play line stands, and what moves it. */
    playPosition: State<Long?> = remember { mutableStateOf(null) },
    onDrag: (Long) -> Unit = {},
    onMove: (Long) -> Unit = {},
    onShare: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    /** Null unless entries are being selected. */
    isSelected: Boolean? = null,
    onSelect: () -> Unit = {}
) {
    var isExpanded by rememberSaveable(event.id) { mutableStateOf(false) }
    val hasAudio = !event.audioFilePath.isNullOrEmpty()
    val playing = stringResource(R.string.playing)
    val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(event.timestamp))

    ExpandableCard(
        isExpanded = isExpanded,
        onToggle = { isExpanded = !isExpanded },
        testTag = "event_${event.id}",
        modifier = Modifier
            .testTag("snore_event_card_${event.id}")
            .semantics { if (isPlaying) stateDescription = playing },
        edge = intensity?.grade?.color(),
        isHighlighted = isPlaying || isSelected == true,
        onClick = if (isSelected != null) onSelect else null,
        trailing = {
            if (isSelected != null) {
                Checkbox(checked = isSelected, onCheckedChange = { onSelect() }, modifier = Modifier.testTag("event_checkbox_${event.id}"))
            } else if (hasAudio) {
                IconButton(onClick = onPlay, modifier = Modifier.testTag("play_button_${event.id}")) {
                    Icon(
                        imageVector = if (isPlaying) AppIcons.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) stringResource(R.string.pause) else stringResource(R.string.play_recording_of, time),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        details = {
            SnoreEventDetails(event, intensity)
            val delete = Triple(stringResource(R.string.delete), "delete_button_${event.id}", onDelete)
            if (hasAudio) {
                EntryActions(
                    Triple(stringResource(R.string.share), "share_audio_button_${event.id}", onShare),
                    Triple(stringResource(R.string.save), "export_audio_button_${event.id}", onSave),
                    delete
                )
            } else {
                EntryActions(delete)
            }
        }
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = time,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.CenterVertically)
            )
            if (intensity != null) {
                IntensityBadge(intensity.grade, Modifier.align(Alignment.CenterVertically).testTag("intensity_${event.id}"))
            }
        }
        SettingText(
            listOfNotNull(
                formatDuration(event.snoringTime), event.snoreCount?.let { pluralStringResource(R.plurals.snore_count, it, it) }
            ).joinToString(", ")
        )
        remember(event) { event.sound() }?.let { EventPlayer(it.startMillis..it.endMillis, playPosition, isPlaying, onDrag, onMove) }
    }
}

/** Appears while the play line is in this recording, whether it is playing or paused. */
@Composable
private fun EventPlayer(range: LongRange, position: State<Long?>, isPlaying: Boolean, onDrag: (Long) -> Unit, onMove: (Long) -> Unit) {
    val second by remember(range) { derivedStateOf { position.value?.takeIf { it in range }?.let { (it - range.first) / 1000 } } }
    val time = stringResource(R.string.position_of, formatClock(second ?: return), formatClock(range.length / 1000))
    PlayTrack({ position.value }, range, listOf(range), time, isPlaying, onDrag, onRelease = { at, _ -> onMove(at.coerceIn(range)) })
    SettingText(time, Modifier.testTag("play_time"))
}
