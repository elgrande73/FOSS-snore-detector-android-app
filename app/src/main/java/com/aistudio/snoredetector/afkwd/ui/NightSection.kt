package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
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
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A screen reader would talk into the recording
        NightChart(view, trace?.points.orEmpty(), state = if (isPlaying) "" else "${sectionTimes(section)}, $text")
        SelectedSection(viewModel, view, section, text, onAnalyse)
        NightLegend(night)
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

/** What the selected section was, and everything that can be done with it. The arrows lead from episode to episode. */
@Composable
private fun SelectedSection(viewModel: SnoreViewModel, view: NightChartState, section: NightEntry, text: String, onAnalyse: ((LongRange) -> Unit)?) {
    val actions = rememberSectionActions(viewModel)
    val pausesForMedia by viewModel.pausesForMedia.collectAsState()
    val event = (section as? NightEntry.Snoring)?.event
    val isPause = pausesForMedia && (section as? NightEntry.NotMonitored)?.reason == Gap.MEDIA
    SelectionBox(
        view, "section", sectionTimes(section), text, NightColor.of(section), isProblem = section.isProblem,
        arrows = if (view.hasEpisodes) R.string.previous_episode to R.string.next_episode else null, arrowsTo = "episode",
        note = if (isPause) stringResource(R.string.steady_sounds_hint) else null
    ) {
        if (onAnalyse != null) SelectionAction(R.string.analysis, "analyse_section_button") { onAnalyse(section.startMillis..section.endMillis) }
        if (view.canPlay(section)) {
            SelectionAction(R.string.share, "share_section_button") { actions.share(section) }
            SelectionAction(R.string.save, "save_section_button") { actions.save(section) }
        }
        if (event != null) SelectionAction(R.string.delete, "delete_section_button") { actions.delete(event) }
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
fun sectionTimes(entry: NightEntry): String {
    val time = rememberTimeFormat(Long.MAX_VALUE)
    return listOf(entry.startMillis, entry.endMillis).map(time).distinct().joinToString(" – ")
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
    // No line ends in the middle of it
    val length = passed?.let { resources.getString(R.string.position_of, formatClock(it), formatClock(entry.seconds.toLong())).replace(' ', '\u00A0') } ?: formatDuration(entry.seconds)
    val text = entryText(resources, entry, (entry as? NightEntry.Snoring)?.let { view.history.intensities[it.event.id]?.grade }, length)
    return if (canPlay || entry is NightEntry.NotMonitored) text else resources.getString(R.string.not_recorded_at, text)
}

/** What can be done with an entry, in the list as well as below the chart. Only an episode can be deleted. */
class SectionActions(val share: (NightEntry) -> Unit, val save: (NightEntry) -> Unit, val delete: (SnoreEvent) -> Unit)

/** Asks where to save, and whether to delete. */
@Composable
fun rememberSectionActions(viewModel: SnoreViewModel): SectionActions {
    val context = LocalContext.current
    fun say(@StringRes text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    var toSave by remember { mutableStateOf<NightEntry?>(null) }
    var toDelete by remember { mutableStateOf<SnoreEvent?>(null) }
    val launcher = rememberLauncherForActivityResult(CreateRecording()) { uri ->
        val entry = toSave
        if (uri != null && entry != null) viewModel.exportRecording(entry, uri) { isSaved -> say(if (isSaved) R.string.recording_saved else R.string.recording_not_saved) }
        toSave = null
    }
    toDelete?.let { event ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_episode_question),
            text = stringResource(if (viewModel.hasOwnRecording(event)) R.string.delete_episode_with_recording else R.string.delete_episode_text),
            onConfirm = { viewModel.deleteEvent(event) },
            onDismiss = { toDelete = null }
        )
    }
    return SectionActions(
        share = { entry -> viewModel.shareRecording(entry) { intent -> if (intent != null) context.startActivity(intent) else say(R.string.recording_gone) } },
        save = { entry ->
            toSave = entry
            viewModel.recordingName(entry)?.let(launcher::launch)
        },
        delete = { toDelete = it }
    )
}
