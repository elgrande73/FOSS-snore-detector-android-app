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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.RecordingSettings
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@get:StringRes
val RecordingMode.title: Int
    get() = when (this) {
        RecordingMode.EPISODES -> R.string.record_episodes
        RecordingMode.STRONGEST -> R.string.record_strongest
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
fun recordingsState(recording: RecordingSettings, keep: KeepRecordings): String {
    val mode = stringResource(recording.mode.title)
    return when {
        recording.mode == RecordingMode.OFF -> mode
        keep == KeepRecordings.ALWAYS -> stringResource(R.string.recordings_state_always, mode)
        else -> stringResource(R.string.recordings_state, mode, stringResource(keep.label))
    }
}

/** What is recorded. Only one at a time, because each of them already has what the one before it has. */
@Composable
fun RecordingModeCard(recording: RecordingSettings, onChange: (RecordingSettings) -> Unit) {
    SettingCard("recording_mode_card") {
        SettingTitle(stringResource(R.string.record_what))
        Column(Modifier.selectableGroup()) {
            for (mode in listOf(RecordingMode.EPISODES, RecordingMode.STRONGEST, RecordingMode.NIGHTS, RecordingMode.OFF)) {
                val isChosen = recording.mode == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(isChosen, role = Role.RadioButton) { onChange(recording.copy(mode = mode)) }
                        .padding(vertical = 8.dp)
                        .testTag("recording_mode_${mode.name.lowercase()}"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = isChosen, onClick = null)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SettingTitle(stringResource(mode.title))
                        SettingText(description(mode, recording))
                    }
                }
                if (isChosen && mode == RecordingMode.STRONGEST) StrongestLength(recording, onChange)
            }
        }
    }
}

@Composable
private fun description(mode: RecordingMode, recording: RecordingSettings): String = when (mode) {
    RecordingMode.EPISODES -> stringResource(R.string.record_episodes_text, SessionRecordingStore.formatSize(SessionRecordingStore.BYTES_PER_HOUR))
    RecordingMode.STRONGEST -> stringResource(R.string.record_strongest_text, recording.strongestSeconds)
    RecordingMode.NIGHTS -> stringResource(R.string.record_nights_text, SessionRecordingStore.formatSize(8 * SessionRecordingStore.BYTES_PER_HOUR))
    RecordingMode.OFF -> stringResource(R.string.record_nothing_text)
}

@Composable
private fun StrongestLength(recording: RecordingSettings, onChange: (RecordingSettings) -> Unit) {
    val range = RecordingSettings.SECONDS_RANGE
    var seconds by remember(recording) { mutableIntStateOf(recording.strongestSeconds) }
    val text = stringResource(R.string.strongest_length, seconds)
    Column(Modifier.padding(start = 32.dp)) {
        SettingText(text)
        SettingSlider(
            value = seconds.toFloat(),
            onValueChange = { seconds = (it / RecordingSettings.SECONDS_STEP).roundToInt() * RecordingSettings.SECONDS_STEP },
            onValueChangeFinished = { onChange(recording.copy(strongestSeconds = seconds)) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first) / RecordingSettings.SECONDS_STEP - 1,
            description = stringResource(R.string.record_strongest),
            state = text,
            modifier = Modifier.testTag("strongest_seconds_slider")
        )
    }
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
