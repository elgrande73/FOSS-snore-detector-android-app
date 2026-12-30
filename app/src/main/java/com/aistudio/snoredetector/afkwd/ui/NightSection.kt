package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightPiece
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.ToDelete
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.util.Locale

/** A night as a chart, and below it the section that is selected. The same wherever a night is shown. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightDetails(
    viewModel: SnoreViewModel,
    history: History,
    night: HistoryNight,
    /** See [loadTrace]. */
    trace: NightTrace?,
    /** With what to look at first, or null for all of it. Null itself if nobody knows what was heard in this night. */
    onAnalyse: ((LongRange?) -> Unit)?
) {
    val view = rememberNightChartState(viewModel, history, night)
    val isPlaying by remember(view) { derivedStateOf { view.isPlaying } }
    val section by remember(view) { derivedStateOf { view.section } }
    val text = sectionText(view, section)
    val marked = view.visible.marked
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A screen reader would talk into the recording
        NightChart(view, trace?.points.orEmpty(), state = if (isPlaying) "" else if (marked != null) "${stringResource(R.string.marked_part)}, ${timesText(marked)}" else "${sectionTimes(section)}, $text")
        if (marked != null) MarkedPartBox(viewModel, view.markedPart, view.visible) else SelectedSection(viewModel, view, section, text, onAnalyse)
        NightLegend(view)
        FlowRow {
            night.sound?.let { LoudestSnoreButton(viewModel, it, trace?.points.orEmpty()) }
            if (onAnalyse != null) TextButton(onClick = { onAnalyse(null) }, modifier = Modifier.testTag("try_settings_button")) { Text(stringResource(R.string.try_button)) }
            if (!view.visible.isAll) TextButton(onClick = { view.window.change { showAll() } }, modifier = Modifier.testTag("whole_night_button")) { Text(stringResource(R.string.whole_night)) }
        }
    }
}

/** Every sound of [sessions]. Null until it is there, and for versions that did not note them. A running session changes whenever it is saved. */
@Composable
fun loadTrace(viewModel: SnoreViewModel, sessions: List<SnoreSession>): NightTrace? {
    val trace by produceState<NightTrace?>(null, sessions) { value = viewModel.loadTrace(sessions) }
    return trace
}

/** What the selected section was, and everything that can be done with it. The arrows lead to the next one of the same kind. */
@Composable
private fun SelectedSection(viewModel: SnoreViewModel, view: NightChartState, section: NightEntry, text: String, onAnalyse: ((LongRange) -> Unit)?) {
    val actions = rememberSectionActions(viewModel)
    val pausesForMedia by viewModel.pausesForMedia.collectAsState()
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    val piece = remember(view, section) { NightPiece(view.night, section) }
    val isPause = pausesForMedia && (section as? NightEntry.NotMonitored)?.reason == Gap.MEDIA
    SelectionBox(
        view, "section", sectionTimes(section), text, NightColor.of(section), isProblem = section.isProblem,
        arrows = if (view.hasOthersLike(section)) NightColor.of(section).let { it.previous to it.next } else null, arrowsTo = "episode",
        note = if (isPause) stringResource(R.string.steady_sounds_hint) else null, written = view.night.noteOf(section)
    ) {
        if (onAnalyse != null) SelectionAction(R.string.analysis, "analyse_section_button") { onAnalyse(section.startMillis..section.endMillis) }
        if (view.canPlay(section)) {
            SelectionAction(R.string.share, "share_section_button") { actions.share(piece) }
            SelectionAction(R.string.save, "save_section_button") { actions.save(piece) }
        }
        if (section.canBeSelected) SelectionAction(R.string.note, "note_section_button") { actions.note(piece) }
        if (view.night.canDelete(section, runningId)) SelectionAction(R.string.delete, "delete_section_button") { actions.delete(piece) }
        SelectionAction(R.string.mark_part, "mark_part_button") { view.visible.mark(view.night.exactTimes(section)) }
        if (isPause) SelectionAction(R.string.listen_all_the_time, "keep_listening_button") { viewModel.updatePausesForMedia(false) }
    }
}

/** Leads to the moment that says most about the night. */
@Composable
private fun LoudestSnoreButton(viewModel: SnoreViewModel, night: NightSound, points: List<TracePoint>) {
    val loudest = remember(night, points) { points.filter { it.isSnore && night.covers(it.startMillis) }.maxByOrNull { it.loudness } } ?: return
    TextButton(
        onClick = { viewModel.playNight(night, night.snap(loudest.startMillis - 2_000, 2_000)) },
        modifier = Modifier.testTag("play_loudest_button")
    ) { Text(stringResource(R.string.loudest_snore)) }
}

/** From when to when it lasted. */
@Composable
fun sectionTimes(entry: NightEntry): String = timesText(entry.startMillis..entry.endMillis, hasSeconds = false)

/** For example "23:31:05 – 23:40:12". Without seconds, a minute is not named twice. */
@Composable
fun timesText(times: LongRange, hasSeconds: Boolean = true): String {
    val time = rememberTimeFormat(if (hasSeconds) 0 else Long.MAX_VALUE)
    return listOf(times.first, times.last).map(time).distinct().joinToString(" – ")
}

/**
 * What [entry] was. Inside a section that can be heard, it also says where the play line is: "Snoring,
 * strong, 0:12 of 2:46". Nobody expects to hear the time in which the app did not listen.
 */
@Composable
private fun sectionText(view: NightChartState, entry: NightEntry): String {
    val resources = currentResources()
    val canPlay = view.canPlay(entry)
    val passed by remember(view, canPlay) { derivedStateOf { view.passedSeconds.takeIf { canPlay } } }
    val length = passed?.let { positionText(it, entry.seconds.toLong()) } ?: formatDuration(entry.seconds)
    val text = entryText(resources, entry, (entry as? NightEntry.Snoring)?.let { view.history.intensities[it.event.id]?.grade }, length)
    val whole = if (canPlay || entry is NightEntry.NotMonitored) text else resources.getString(R.string.not_recorded_at, text)
    return listOfNotNull(whole, heardText(resources, entry)?.replaceFirstChar { it.titlecase(Locale.getDefault()) }).joinToString("\n")
}

/** For example "0:12 of 2:46". No line ends in the middle of it. */
@Composable
fun positionText(passedSeconds: Long, seconds: Long): String = stringResource(R.string.position_of, formatClock(passedSeconds), formatClock(seconds)).replace(' ', '\u00A0')

/** What can be done with a piece of a night, in the list as well as below the chart. */
class SectionActions(val share: (NightPiece) -> Unit, val save: (NightPiece) -> Unit, val delete: (NightPiece) -> Unit, val note: (NightPiece) -> Unit)

/** Asks where to save, what to delete and what to note. @param onDelete when that was chosen */
@Composable
fun rememberSectionActions(viewModel: SnoreViewModel, onDelete: () -> Unit = {}): SectionActions {
    val context = LocalContext.current
    fun say(@StringRes text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    var toSave by remember { mutableStateOf<NightPiece?>(null) }
    var toDelete by remember { mutableStateOf<NightPiece?>(null) }
    var toNote by remember { mutableStateOf<NightPiece?>(null) }
    val chooseFile = rememberFilePicker(CreateRecording()) { uri ->
        val piece = toSave
        if (uri != null && piece != null) viewModel.exportRecording(piece, uri) { isSaved -> say(if (isSaved) R.string.recording_saved else R.string.recording_not_saved) }
        toSave = null
    }
    toNote?.let { piece ->
        val note = piece.entry?.let(piece.night::noteOf).orEmpty()
        NoteDialog(subjectText(piece), note, viewModel.history.value?.labels.orEmpty(), onSave = { viewModel.setNote(piece, it) }, onDismiss = { toNote = null })
    }
    toDelete?.let { piece ->
        val what = remember(piece) { ToDelete.of(piece) }
        val subject = subjectText(piece)
        DeleteDialog(
            what, subject,
            onChoose = {
                viewModel.delete(what, it)
                onDelete()
            },
            onDismiss = { toDelete = null }
        )
    }
    return SectionActions(
        share = { piece -> viewModel.shareRecording(piece) { intent -> if (intent != null) context.startActivity(intent) else say(R.string.recording_gone) } },
        save = { piece ->
            toSave = piece
            viewModel.recordingName(piece)?.let(chooseFile)
        },
        delete = { toDelete = it },
        note = { toNote = it }
    )
}

/** What a dialog is about, for example "Snoring, 1 min 24 s, 23:31:05 – 23:32:29". */
@Composable
private fun subjectText(piece: NightPiece): String = listOfNotNull(piece.entry?.let { entryText(currentResources(), it) }, timesText(piece.times)).joinToString(", ")
