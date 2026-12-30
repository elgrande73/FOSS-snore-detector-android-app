package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyboardShortcutsCard(shortcut: KeyChord, onShortcutChange: (KeyChord) -> Unit) {
    var showList by rememberSaveable { mutableStateOf(false) }
    var showRecorder by rememberSaveable { mutableStateOf(false) }

    SettingCard("keyboard_shortcuts_card") {
        SettingTitle(stringResource(R.string.keyboard))
        SettingText(stringResource(R.string.keyboard_text))
        LabelValueRow(stringResource(R.string.start_or_stop), shortcut.label())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { showRecorder = true },
                modifier = Modifier.testTag("change_shortcut_button")
            ) { Text(stringResource(R.string.change_shortcut)) }
            TextButton(onClick = { showList = true }, modifier = Modifier.testTag("show_shortcuts_button")) { Text(stringResource(R.string.show_shortcuts)) }
        }
    }

    if (showList) ShortcutListDialog(shortcut) { showList = false }
    if (showRecorder) {
        ShortcutRecorderDialog(
            current = shortcut,
            onSave = {
                onShortcutChange(it)
                showRecorder = false
            },
            onDismiss = { showRecorder = false }
        )
    }
}

/** With the key names of the language, for example "Strg+M" in German. */
@Composable
private fun KeyChord.label(): String = label(
    ctrl = stringResource(R.string.key_ctrl), alt = stringResource(R.string.key_alt),
    shift = stringResource(R.string.key_shift), space = stringResource(R.string.key_space)
)

@Composable
private fun ShortcutRecorderDialog(current: KeyChord, onSave: (KeyChord) -> Unit, onDismiss: () -> Unit) {
    var recorded by remember { mutableStateOf(current) }
    var isRejected by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shortcut_title), fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            // In here, because the dialog's content comes later than the dialog itself
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.shortcut_prompt))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            val chord = KeyChord.of(event.nativeKeyEvent)
                            if (chord.isAllowedForMonitoring) {
                                if (event.type == KeyEventType.KeyDown) recorded = chord
                                isRejected = false
                                true
                            } else {
                                // Tab, Enter and Escape still have to work, and a modifier alone is half a shortcut
                                if (event.type == KeyEventType.KeyDown && chord.isTyped) isRejected = true
                                false
                            }
                        }
                        .focusable()
                        .padding(12.dp)
                        .testTag("shortcut_recorder"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(recorded.label(), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                if (isRejected) {
                    Text(
                        text = stringResource(R.string.shortcut_rejected),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp
                    )
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(recorded) }) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            TextButton(onClick = { recorded = KeyChord.DEFAULT_MONITORING }) { Text(stringResource(R.string.use_default)) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShortcutListDialog(monitoring: KeyChord, onDismiss: () -> Unit) {
    val groups = listOf(
        stringResource(R.string.everywhere) to listOf(
            monitoring.label() to stringResource(R.string.start_or_stop),
            stringResource(R.string.keys_tabs, stringResource(R.string.key_ctrl)) to AppTab.entries.map { stringResource(it.label) }.joinToString(", "),
            stringResource(R.string.keys_move) to stringResource(R.string.move_between_controls),
            stringResource(R.string.key_enter) to stringResource(R.string.press_control),
            "?" to stringResource(R.string.this_list)
        ),
        stringResource(R.string.section_recordings) to listOf(
            stringResource(R.string.key_space) to stringResource(R.string.play_or_pause),
            "N" to stringResource(R.string.next_recording),
            "P" to stringResource(R.string.previous_recording),
            stringResource(R.string.keys_left_right) to stringResource(R.string.move_play_line),
            "A" to stringResource(R.string.autoplay_on_off)
        )
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("shortcut_list_dialog"),
        title = { Text(stringResource(R.string.shortcuts_title), fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groups.forEach { (title, shortcuts) ->
                    Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    shortcuts.forEach { (keys, action) ->
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(keys, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 12.dp))
                            Text(action)
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.shortcuts_note),
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
    )
}
