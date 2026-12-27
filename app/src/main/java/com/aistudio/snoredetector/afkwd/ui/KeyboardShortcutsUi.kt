package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyboardShortcutsCard(shortcut: KeyChord, onShortcutChange: (KeyChord) -> Unit) {
    var showList by rememberSaveable { mutableStateOf(false) }
    var showRecorder by rememberSaveable { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().testTag("keyboard_shortcuts_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Keyboard Shortcuts",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "With a keyboard connected, you can use the whole app without touching the screen. Shortcuts work while the app is open.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LabelValueRow("Start or stop monitoring", shortcut.toString())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showRecorder = true },
                    modifier = Modifier.testTag("change_shortcut_button")
                ) { Text("Change shortcut") }
                TextButton(onClick = { showList = true }) { Text("Show all shortcuts") }
            }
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

@Composable
private fun ShortcutRecorderDialog(current: KeyChord, onSave: (KeyChord) -> Unit, onDismiss: () -> Unit) {
    var recorded by remember { mutableStateOf(current) }
    var isRejected by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start/stop shortcut", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            // In here, because the dialog's content comes later than the dialog itself
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Press the new shortcut on your keyboard: Ctrl or Alt with a letter or Space, or one of F1 to F12.")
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
                    Text(recorded.toString(), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                if (isRejected) {
                    Text(
                        text = "That key can't be used. A single letter would start monitoring by accident, and some combinations are taken by Android.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp
                    )
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(recorded) }) { Text("Save") } },
        dismissButton = {
            TextButton(onClick = { recorded = KeyChord.DEFAULT_MONITORING }) { Text("Use default") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShortcutListDialog(monitoring: KeyChord, onDismiss: () -> Unit) {
    val groups = listOf(
        "Everywhere" to listOf(
            monitoring.toString() to "Start or stop monitoring",
            "Ctrl+1 … Ctrl+5" to AppTab.entries.joinToString(", ") { it.label },
            "Tab, arrows" to "Move between controls",
            "Enter" to "Press the outlined control",
            "?" to "This list"
        ),
        "History" to listOf(
            "Space" to "Play or stop the recording",
            "N" to "Next recording",
            "P" to "Previous recording",
            "A" to "Autoplay on or off"
        )
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("shortcut_list_dialog"),
        title = { Text("Keyboard shortcuts", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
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
                    text = "Android gives no app the keyboard while another one is open. To start monitoring from anywhere, turn on Automation Control in Settings and let a key-mapping app send its start and stop commands.",
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
