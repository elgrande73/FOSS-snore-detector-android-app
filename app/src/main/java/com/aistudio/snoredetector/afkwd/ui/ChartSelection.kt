package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.viewmodel.NightPlayerKeys

/** What is selected in a chart: always what the play line is at. */
interface ChartSelection : NightPlayerKeys {
    val isPlaying: Boolean

    /** Whether it can be heard. */
    val canPlay: Boolean

    /** Whether [skip] leads anywhere. */
    fun canSkip(step: Int): Boolean
}

/**
 * Says below a chart what is selected in it, with the button to hear it, the arrows to the next one, and
 * whatever else can be done with it.
 *
 * @param kind for the tags of tests
 * @param arrows what the one back and the one forward are called, or null if there is nowhere to go
 * @param arrowsTo for the tags of tests
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SelectionBox(
    selection: ChartSelection,
    kind: String,
    title: String?,
    text: String,
    color: NightColor?,
    arrows: Pair<Int, Int>?,
    arrowsTo: String = kind,
    isProblem: Boolean = false,
    note: String? = null,
    /** What the user has noted about it. */
    written: String? = null,
    /** At the place of the arrows. */
    trailing: @Composable () -> Unit = {},
    /** What moves something in the chart, in lines of its own. */
    controls: @Composable () -> Unit = {},
    actions: @Composable () -> Unit
) {
    val isPlaying by remember(selection) { derivedStateOf { selection.isPlaying } }
    val canPlay by remember(selection) { derivedStateOf { selection.canPlay } }
    val colors = MaterialTheme.colorScheme
    val isNarrow = isNarrowForText()
    val density = LocalDensity.current
    var height by remember(density) { mutableStateOf(TWO_LINES) }
    val arrowButtons: @Composable () -> Unit = {
        if (arrows != null) Row {
            Arrow(selection, -1, Icons.AutoMirrored.Filled.KeyboardArrowLeft, arrows.first, "previous_${arrowsTo}_button")
            Arrow(selection, 1, Icons.AutoMirrored.Filled.KeyboardArrowRight, arrows.second, "next_${arrowsTo}_button")
        }
    }
    Surface(Modifier.fillMaxWidth().testTag("selected_$kind"), shape = RoundedCornerShape(16.dp), color = colors.surface) {
        Column(Modifier.padding(4.dp)) {
            // The buttons must not move from one to the next. So they are at the top, and the texts have as much room as they
            // ever needed: at the end of a page, everything moves down when something gets lower
            Column(Modifier.heightIn(min = height).onSizeChanged { height = maxOf(height, with(density) { it.height.toDp() }) }) {
                Row(Modifier.heightIn(min = TWO_LINES).padding(top = 4.dp)) {
                    FilledIconButton(onClick = selection::playOrPause, enabled = isPlaying || canPlay, modifier = Modifier.testTag("play_night_button")) {
                        Icon(if (isPlaying) AppIcons.Pause else Icons.Default.PlayArrow, contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play))
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(start = 8.dp, end = 8.dp, top = 4.dp)
                            .semantics(mergeDescendants = true) {}
                    ) {
                        if (title != null) Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface, modifier = Modifier.testTag("${kind}_title"))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (color != null) NightSwatch(color, Modifier.padding(top = 4.dp))
                            Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = if (isProblem) colors.error else colors.onSurfaceVariant, modifier = Modifier.testTag("${kind}_text"))
                        }
                    }
                    if (!isNarrow) arrowButtons()
                    trailing()
                }
                if (note != null) SettingText(note, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                if (written != null) NoteText(written, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            controls()
            FlowRow {
                if (isNarrow) arrowButtons()
                actions()
            }
        }
    }
}

/** Of text, with what is around it. */
private val TWO_LINES = 64.dp

@Composable
private fun Arrow(selection: ChartSelection, step: Int, icon: ImageVector, @StringRes label: Int, testTag: String) {
    val leads by remember(selection, step) { derivedStateOf { selection.canSkip(step) } }
    IconButton(onClick = { selection.skip(step) }, enabled = leads, modifier = Modifier.testTag(testTag)) { Icon(icon, contentDescription = stringResource(label)) }
}

@Composable
fun SelectionAction(@StringRes label: Int, testTag: String, onClick: () -> Unit) = TextButton(onClick, Modifier.testTag(testTag)) { Text(stringResource(label)) }
