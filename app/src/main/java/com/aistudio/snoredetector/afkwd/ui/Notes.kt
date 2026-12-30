package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.EntryFilter
import com.aistudio.snoredetector.afkwd.data.Heard
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.Note

// What helps to find an entry again: what the user wrote about it, and what was heard. See "Notes" in CONCEPT.md

@get:StringRes
val Heard.label: Int
    get() = when (this) {
        Heard.TALKING -> R.string.heard_talking
        Heard.BREATHING -> R.string.heard_breathing
        Heard.COUGHING -> R.string.heard_coughing
        Heard.NOISE -> R.string.heard_noise
        Heard.MOVEMENT -> R.string.heard_movement
        Heard.TOO_QUIET -> R.string.heard_too_quiet
        Heard.LIKE_A_VOICE -> R.string.heard_voice
        Heard.UNLIKE_A_SNORE -> R.string.heard_unlike
        Heard.NOT_REPEATED -> R.string.heard_single
        Heard.SILENCE -> R.string.heard_silence
    }

/** For example "talking, steady noise". Null for an episode, and if nobody noted it. */
fun heardText(resources: Resources, entry: NightEntry): String? =
    (entry as? NightEntry.Quiet)?.heard?.takeIf { it.isNotEmpty() }?.joinToString(", ") { resources.getString(it.label) }

/** Tells in the list that there is a note, but not which one. */
@Composable
fun NoteSign(modifier: Modifier = Modifier) =
    Icon(AppIcons.Label, contentDescription = stringResource(R.string.has_note), tint = MaterialTheme.colorScheme.primary, modifier = modifier.size(16.dp).testTag("note_sign"))

/** The note itself, where an entry is open. */
@Composable
fun NoteText(note: String, modifier: Modifier = Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(AppIcons.Label, contentDescription = stringResource(R.string.note), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp).size(16.dp))
    SettingText(note, Modifier.testTag("note_text"))
}

/** @param common labels to choose from with a tap */
@Composable
fun NoteDialog(subject: String, note: String, common: List<String>, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("note_dialog"),
        title = { Text(stringResource(R.string.note)) },
        text = { NoteEditor(subject, text, common, onChange = { text = it }) },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(text)
                    onDismiss()
                },
                modifier = Modifier.testTag("save_note_button")
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoteEditor(subject: String, text: String, common: List<String>, onChange: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(subject)
        OutlinedTextField(
            value = text, onValueChange = { onChange(it.take(Note.MAX_LENGTH)) }, maxLines = 4,
            supportingText = { Text(stringResource(R.string.note_hint)) }, modifier = Modifier.fillMaxWidth().testTag("note_field")
        )
        val written = Note(startMillis = 0, endMillis = 0, text = text).labels.map { it.lowercase() }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (label in common.filter { it.lowercase() !in written }.take(MOST_OFFERED)) SuggestionChip(
                onClick = { onChange(if (text.isBlank()) label else "${text.trimEnd().trimEnd(',')}, $label") },
                label = { Text(label.shortened()) }, modifier = Modifier.testTag("offered_$label")
            )
        }
    }
}

/**
 * Looks for notes and for what was heard, with a text or with one of the most common ones.
 *
 * @param onSearch with the text and with what the app calls like that
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchPanel(history: History, filter: EntryFilter, onSearch: (String, Set<Heard>) -> Unit) {
    val resources = currentResources()
    val focus = LocalFocusManager.current
    fun search(text: String) = onSearch(text, if (text.isBlank()) emptySet() else Heard.entries.filter { resources.getString(it.label).contains(text.trim(), ignoreCase = true) }.toSet())
    Column(Modifier.fillMaxWidth().testTag("search_panel")) {
        OutlinedTextField(
            value = filter.text, onValueChange = ::search, singleLine = true,
            placeholder = { Text(stringResource(R.string.search_hint)) },
            trailingIcon = {
                if (filter.text.isNotEmpty()) IconButton(onClick = { search("") }, modifier = Modifier.testTag("clear_search_button")) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.clear_search))
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().testTag("search_field")
        )
        val common = remember(history, resources) { (history.labels.take(MOST_OFFERED) + history.words.map { resources.getString(it.label) }).distinctBy { it.lowercase() } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (label in common) {
                val isChosen = filter.text.trim().equals(label, ignoreCase = true)
                FilterChip(selected = isChosen, onClick = { search(if (isChosen) "" else label) }, label = { Text(label.shortened()) }, modifier = Modifier.testTag("search_$label"))
            }
        }
    }
}

/** Whole notes can be long, but a button must not be. */
internal fun String.shortened(): String = if (length <= LONGEST_LABEL) this else take(LONGEST_LABEL - 1).trimEnd() + "…"

private const val LONGEST_LABEL = 20
private const val MOST_OFFERED = 6
