package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    /** Null if nobody knows what was heard in this night. */
    onAnalyse: ((LongRange) -> Unit)?,
    /** More buttons for the night as a whole. */
    actions: @Composable () -> Unit = {}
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
            actions()
            if (!view.visible.isAll) TextButton(onClick = { view.timeline.change { showAll() } }, modifier = Modifier.testTag("whole_night_button")) { Text(stringResource(R.string.whole_night)) }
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedSection(viewModel: SnoreViewModel, view: NightChartState, section: NightEntry, text: String, onAnalyse: ((LongRange) -> Unit)?) {
    val actions = rememberEpisodeActions(viewModel)
    val detection by viewModel.detection.collectAsState()
    val isPlaying by remember(view) { derivedStateOf { view.isPlaying } }
    val canPlay = view.canPlay(section)
    val colors = MaterialTheme.colorScheme
    val isNarrow = isNarrowForText()
    val arrows: @Composable () -> Unit = {
        if (view.hasEpisodes) Row {
            EpisodeArrow(view, -1, Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.previous_episode, "previous_episode_button")
            EpisodeArrow(view, 1, Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.next_episode, "next_episode_button")
        }
    }
    Surface(Modifier.fillMaxWidth().testTag("selected_section"), shape = RoundedCornerShape(16.dp), color = colors.surface) {
        Column(Modifier.padding(4.dp)) {
            // As high for one line of text as for two, so that nothing jumps from section to section
            Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(onClick = view::playOrPause, enabled = isPlaying || canPlay, modifier = Modifier.testTag("play_night_button")) {
                    Icon(if (isPlaying) AppIcons.Pause else Icons.Default.PlayArrow, contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play))
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .semantics(mergeDescendants = true) {}
                ) {
                    Text(sectionTimes(section), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface, modifier = Modifier.testTag("section_times"))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NightSwatch(NightColor.of(section), Modifier.padding(top = 4.dp))
                        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant, modifier = Modifier.testTag("section_text"))
                    }
                }
                if (!isNarrow) arrows()
            }
            val event = (section as? NightEntry.Snoring)?.event
            val isPause = detection.ignoreDuringMediaPlayback && (section as? NightEntry.NotMonitored)?.reason == Gap.MEDIA
            if (isPause) SettingText(stringResource(R.string.steady_sounds_hint), Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            FlowRow {
                @Composable
                fun Action(@StringRes label: Int, testTag: String, onClick: () -> Unit) = TextButton(onClick, Modifier.testTag(testTag)) { Text(stringResource(label)) }
                if (isNarrow) arrows()
                if (onAnalyse != null) Action(R.string.timeline, "analyse_section_button") { onAnalyse(section.startMillis..section.endMillis) }
                if (event != null && canPlay) {
                    Action(R.string.share, "share_section_button") { actions.share(event) }
                    Action(R.string.save, "save_section_button") { actions.save(event) }
                }
                if (event != null) Action(R.string.delete, "delete_section_button") { actions.delete(event) }
                if (isPause) Action(R.string.listen_all_the_time, "keep_listening_button") { viewModel.updateIgnoreDuringMediaPlayback(false) }
            }
        }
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

@Composable
private fun EpisodeArrow(view: NightChartState, step: Int, icon: ImageVector, @StringRes label: Int, testTag: String) {
    val leads by remember(view, step) { derivedStateOf { view.neighbour(step) != null } }
    IconButton(onClick = { view.skip(step) }, enabled = leads, modifier = Modifier.testTag(testTag)) { Icon(icon, contentDescription = stringResource(label)) }
}

@Composable
private fun sectionTimes(entry: NightEntry): String {
    val time = rememberTimeFormat(Long.MAX_VALUE)
    return listOf(entry.startMillis, entry.endMillis).map(time).distinct().joinToString(" – ")
}

/**
 * What [entry] was, in the words of the legend: "Snoring, strong, 2 min 46 s" or "No snoring, 19 min, not
 * recorded". Inside a section that can be heard, it also says where the play line is: "Snoring, strong, 0:12 of 2:46".
 */
@Composable
private fun sectionText(view: NightChartState, entry: NightEntry): String {
    val resources = currentResources()
    val canPlay = view.canPlay(entry)
    val passed by remember(view, canPlay) { derivedStateOf { view.passedSeconds.takeIf { canPlay } } }
    val length = (passed?.let { resources.getString(R.string.position_of, formatClock(it), formatClock(entry.seconds.toLong())) } ?: formatDuration(entry.seconds)).replace(' ', '\u00A0')
    fun words(vararg texts: Int?) = texts.filterNotNull().map { resources.getString(it).afterColon() }
    val color = resources.getString(NightColor.of(entry).label)
    val text = when (entry) {
        is NightEntry.Snoring -> listOf(color) + words(view.history.intensities[entry.event.id]?.grade?.title) + length
        is NightEntry.Quiet -> listOf(color, length)
        is NightEntry.NotMonitored -> return (listOf(color, length) + resources.getString(entry.reason.text)).joinToString(", ")
    }.joinToString(", ")
    return if (canPlay) text else resources.getString(R.string.not_recorded_at, text)
}

@get:StringRes
private val Gap?.text: Int
    get() = when (this) {
        null -> R.string.because_break
        Gap.MEDIA -> R.string.because_media
        Gap.MICROPHONE -> R.string.because_microphone
        Gap.INTERRUPTED -> R.string.because_interrupted
    }

/** What can be done with an episode, in the list as well as below the chart. */
class EpisodeActions(val share: (SnoreEvent) -> Unit, val save: (SnoreEvent) -> Unit, val delete: (SnoreEvent) -> Unit)

/** Asks where to save, and whether to delete. */
@Composable
fun rememberEpisodeActions(viewModel: SnoreViewModel): EpisodeActions {
    val context = LocalContext.current
    fun say(@StringRes text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    var toSave by remember { mutableStateOf<SnoreEvent?>(null) }
    var toDelete by remember { mutableStateOf<SnoreEvent?>(null) }
    val launcher = rememberLauncherForActivityResult(CreateRecording()) { uri ->
        val event = toSave
        if (uri != null && event != null) viewModel.exportRecording(event, uri) { isSaved -> say(if (isSaved) R.string.recording_saved else R.string.recording_not_saved) }
        toSave = null
    }
    toDelete?.let { event ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_episode_question),
            text = stringResource(if (event.audioFilePath != null) R.string.delete_episode_with_recording else R.string.delete_episode_text),
            onConfirm = { viewModel.deleteEvent(event) },
            onDismiss = { toDelete = null }
        )
    }
    return EpisodeActions(
        share = { event -> viewModel.shareRecording(event) { intent -> if (intent != null) context.startActivity(intent) else say(R.string.recording_gone) } },
        save = { event ->
            toSave = event
            viewModel.recordingName(event)?.let(launcher::launch)
        },
        delete = { toDelete = it }
    )
}
