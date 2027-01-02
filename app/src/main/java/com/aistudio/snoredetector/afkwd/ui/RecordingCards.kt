package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import kotlinx.coroutines.launch

@get:StringRes
val RecordingMode.title: Int
    get() = when (this) {
        RecordingMode.EPISODES -> R.string.record_episodes
        RecordingMode.NIGHTS -> R.string.record_nights
        RecordingMode.OFF -> R.string.record_nothing
    }

@get:StringRes
private val KeepRecordings.label: Int
    get() = when (this) {
        KeepRecordings.WEEK -> R.string.keep_week
        KeepRecordings.MONTH -> R.string.keep_month
        KeepRecordings.QUARTER -> R.string.keep_quarter
        KeepRecordings.ALWAYS -> R.string.keep_always
    }

/** For example "Whole nights, kept for 1 month". */
@Composable
fun recordingsState(recording: RecordingMode, keep: KeepRecordings): String {
    val mode = stringResource(recording.title)
    return when {
        recording == RecordingMode.OFF -> mode
        keep == KeepRecordings.ALWAYS -> stringResource(R.string.recordings_state_always, mode)
        else -> stringResource(R.string.recordings_state, mode, stringResource(keep.label))
    }
}

/** What is going to be recorded, as a sentence. @param keep for how long, if that is to be said as well */
@Composable
fun recordingInWords(recording: RecordingMode, keep: KeepRecordings?): String = when {
    recording == RecordingMode.OFF -> stringResource(R.string.records_nothing)
    recording == RecordingMode.EPISODES -> stringResource(R.string.records_episodes)
    keep == null || keep == KeepRecordings.ALWAYS -> stringResource(R.string.records_night)
    else -> stringResource(R.string.records_night_for, stringResource(keep.label))
}

/**
 * What is recorded. Only one at a time, because each of them already has what the one before it has.
 *
 * @param ear whether the AI is here. The choice only matters to it for nights that it has not heard
 */
@Composable
fun RecordingModeCard(recording: RecordingMode, ear: EarState, onChange: (RecordingMode) -> Unit) {
    SettingCard("recording_mode_card") {
        SettingTitle(stringResource(R.string.record_what))
        Column(Modifier.selectableGroup()) {
            for (mode in listOf(RecordingMode.EPISODES, RecordingMode.NIGHTS, RecordingMode.OFF)) {
                val isChosen = recording == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(isChosen, role = Role.RadioButton) { onChange(mode) }
                        .padding(vertical = 8.dp)
                        .testTag("recording_mode_${mode.name.lowercase()}"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = isChosen, onClick = null)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SettingTitle(stringResource(mode.title))
                        SettingText(description(mode))
                    }
                }
            }
        }
        if (ear != EarState.Unsupported) {
            HorizontalDivider()
            SettingText(stringResource(if (ear is EarState.Ready) R.string.record_with_ai else R.string.record_without_ai), Modifier.testTag("recordings_and_ai"))
        }
    }
}

@Composable
private fun description(mode: RecordingMode): String = when (mode) {
    RecordingMode.EPISODES -> stringResource(R.string.record_episodes_text, SessionRecordingStore.formatSize(SessionRecordingStore.BYTES_PER_HOUR))
    RecordingMode.NIGHTS -> stringResource(R.string.record_nights_text, SessionRecordingStore.formatSize(8 * SessionRecordingStore.BYTES_PER_HOUR))
    RecordingMode.OFF -> stringResource(R.string.record_nothing_text)
}

/** For how long recordings are kept, whatever kind they are. Asks before anything is deleted at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeepRecordingsCard(viewModel: SnoreViewModel) {
    val keep by viewModel.keepRecordings.collectAsState()
    val space by viewModel.recordingSpace.collectAsState()
    val scope = rememberCoroutineScope()
    var asksAbout by remember { mutableStateOf<Pair<KeepRecordings, Int>?>(null) }
    LaunchedEffect(Unit) { viewModel.refreshClipStorage() }

    SettingCard("keep_recordings_card") {
        SettingTitle(stringResource(R.string.keep_recordings))
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeepRecordings.entries.forEach { option ->
                FilterChip(
                    selected = keep == option,
                    onClick = {
                        scope.launch {
                            val old = viewModel.countRecordingsOlderThan(option)
                            if (old > 0) asksAbout = option to old else viewModel.updateKeepRecordings(option)
                        }
                    },
                    label = { Text(stringResource(option.label)) },
                    modifier = Modifier.testTag("keep_${option.name.lowercase()}")
                )
            }
        }
        SettingText(stringResource(R.string.recordings_size, SessionRecordingStore.formatSize(space.used), SessionRecordingStore.formatSize(space.free)))
    }

    asksAbout?.let { (option, old) ->
        ConfirmDeleteDialog(
            title = pluralStringResource(R.plurals.delete_recordings_question, old, old),
            text = stringResource(R.string.delete_old_text, stringResource(option.label)),
            onConfirm = { viewModel.updateKeepRecordings(option) },
            onDismiss = { asksAbout = null }
        )
    }
}
