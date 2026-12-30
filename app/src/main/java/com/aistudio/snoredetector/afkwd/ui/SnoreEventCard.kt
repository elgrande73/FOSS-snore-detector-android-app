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
import com.aistudio.snoredetector.afkwd.data.EntrySound
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import java.util.Date

/** A snoring episode: when, how intense and how long. The numbers and the rest open with a tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnoreEventCard(
    event: SnoreEvent,
    intensity: SnoreIntensity?,
    /** From the first snore to the last one. */
    seconds: Double = event.durationSeconds,
    /** Null if nothing was recorded. */
    sound: EntrySound?,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    /** Where the play line stands, and what moves it. */
    playPosition: State<Long?> = remember { mutableStateOf(null) },
    onDrag: (Long) -> Unit = {},
    onMove: (Long) -> Unit = {},
    onShare: () -> Unit,
    onSave: () -> Unit,
    /** Null while its night is still going on. */
    onDelete: (() -> Unit)?,
    /** What the user has written about it. */
    note: String? = null,
    onNote: () -> Unit = {},
    /** Null if nobody knows what else was heard. */
    onAnalyse: (() -> Unit)? = null,
    /** Null unless entries are being selected. */
    isSelected: Boolean? = null,
    onSelect: () -> Unit = {},
    /** Null if it can't be selected. */
    onStartSelecting: (() -> Unit)? = null
) {
    var isExpanded by rememberSaveable(event.id) { mutableStateOf(false) }
    val hasAudio = sound != null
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
        onLongClick = if (isSelected != null) null else onStartSelecting,
        onLongClickLabel = stringResource(R.string.select),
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
            if (note != null) NoteText(note)
            val actions = listOfNotNull(
                onAnalyse?.let { Triple(stringResource(R.string.analysis), "show_in_analysis_${event.id}", it) },
                if (hasAudio) Triple(stringResource(R.string.share), "share_audio_button_${event.id}", onShare) else null,
                if (hasAudio) Triple(stringResource(R.string.save), "export_audio_button_${event.id}", onSave) else null,
                Triple(stringResource(R.string.note), "note_button_${event.id}", onNote),
                onDelete?.let { Triple(stringResource(R.string.delete), "delete_button_${event.id}", it) }
            )
            EntryActions(*actions.toTypedArray())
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
            if (note != null) NoteSign(Modifier.align(Alignment.CenterVertically))
        }
        SettingText(
            listOfNotNull(
                formatDuration(seconds), event.snoreCount?.let { pluralStringResource(R.plurals.snore_count, it, it) }
            ).joinToString(", ")
        )
        if (sound != null) EntryPlayer(sound.startMillis..sound.endMillis, playPosition, isPlaying, onDrag, onMove)
    }
}

/** Appears while the play line is in this recording, whether it is playing or paused. */
@Composable
fun EntryPlayer(range: LongRange, position: State<Long?>, isPlaying: Boolean, onDrag: (Long) -> Unit, onMove: (Long) -> Unit) {
    val second by remember(range, position) { derivedStateOf { position.value?.takeIf { it in range }?.let { (it - range.first) / 1000 } } }
    val time = stringResource(R.string.position_of, formatClock(second ?: return), formatClock(range.length / 1000))
    PlayTrack({ position.value }, range, time, isPlaying, onDrag, onRelease = { onMove(it.coerceIn(range)) })
    SettingText(time, Modifier.testTag("play_time"))
}
