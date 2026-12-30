package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightPart
import com.aistudio.snoredetector.afkwd.data.Recorded
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import com.aistudio.snoredetector.afkwd.schedule.OldNightsProgress
import com.aistudio.snoredetector.afkwd.viewmodel.EarController
import com.aistudio.snoredetector.afkwd.viewmodel.OldNightsPlan
import java.util.Locale

@get:StringRes
private val Recorded.text: Int
    get() = when (this) {
        Recorded.EVERYTHING -> R.string.whole_night_recorded
        Recorded.EPISODES -> R.string.episodes_recorded
        Recorded.PARTLY -> R.string.partly_recorded
        Recorded.NOTHING -> R.string.no_recording
    }

/** Its name within a sentence. */
fun Listener.nameIn(resources: Resources): String = resources.getString(R.string.judge_name, resources.getString(title))

private fun String.asSentence() = replaceFirstChar { it.titlecase(Locale.getDefault()) }

/**
 * Who judged a night and what was recorded of it, for example: Judged by "Classic with AI", whole night recorded. An open night
 * also says it of each of its sessions if they differ, the newest first, and why the chosen one could not judge. See "Who listens" in
 * CONCEPT.md.
 */
@Composable
fun NightOrigin(night: HistoryNight, ear: EarController, isOpen: Boolean) {
    val state by ear.state.collectAsState()
    val resources = currentResources()
    val parts = night.parts
    // Without the AI, it was always Classic
    val namesJudge = parts.any { it.hasSounds } && (state is EarState.Ready || parts.any { it.lacksNetwork || it.judge?.usesNetwork == true })
    SettingText(originOf(resources, night, namesJudge), Modifier.testTag("night_origin"))
    if (!isOpen) return
    val time = rememberTimeFormat(Long.MAX_VALUE)
    if (parts.distinctBy { it.recording to (if (namesJudge) it.judge else null) }.size > 1) for (part in parts.asReversed()) {
        SettingText(originOf(resources, part, namesJudge, time), Modifier.testTag("night_part"))
    }
    val missing = parts.filter { it.lacksNetwork }.map { it.sessionId }
    if (missing.isNotEmpty() && state is EarState.Ready) NotHeard(ear, missing, isAll = missing.size == parts.size, night.recording)
}

private fun originOf(resources: Resources, night: HistoryNight, namesJudge: Boolean): String {
    val recorded = resources.getString(night.recording.text)
    if (!namesJudge) return recorded.asSentence()
    // The AI first. Classic only judged what was left for it
    val judges = night.parts.map { it.judge }.distinct().sortedByDescending { it?.ordinal ?: -1 }
        .map { it?.nameIn(resources) ?: resources.getString(R.string.older_version) }
    return resources.getString(R.string.judged_and_recorded, judges.reduceRight { name, others -> resources.getString(R.string.one_and_other, name, others) }, recorded)
}

private fun originOf(resources: Resources, part: NightPart, namesJudge: Boolean, time: (Long) -> String): String {
    val times = listOf(part.startMillis, part.endMillis).map(time).distinct().joinToString(" – ")
    val recorded = resources.getString(if (part.recording == Recorded.EVERYTHING) R.string.all_recorded else part.recording.text)
    return if (namesJudge) resources.getString(R.string.part_of_night, times, part.judge?.nameIn(resources) ?: resources.getString(R.string.older_version_short), recorded)
    else resources.getString(R.string.title_with_limit, times, recorded)
}

/**
 * Why the AI could not judge, and whether that can change. It can if everything was recorded.
 *
 * @param sessions those that it has not heard
 * @param isAll whether these are all sessions of the night. Otherwise only says what is going to change
 * @param recording what was recorded of the night
 */
@Composable
fun NotHeard(ear: EarController, sessions: List<Long>, isAll: Boolean, recording: Recorded) {
    val plan by ear.oldNights.collectAsState()
    val progress by OldNightsJob.progress.collectAsState()
    if (recording == Recorded.EVERYTHING || recording == Recorded.PARTLY) {
        // Again when a night is done
        LaunchedEffect(progress?.nights) { ear.lookForOldNights() }
        if (plan == null) return
    }
    val waiting = plan?.takeIf { it.nights.canHear(sessions) }
    if (waiting == null && !isAll) return
    Text(
        waiting?.takeIf { progress != null }?.let { oldNightsText(it, progress) } ?: stringResource(
            when {
                waiting != null -> if (waiting.isPlanned) R.string.night_will_be_heard else R.string.night_can_be_heard
                recording == Recorded.EVERYTHING -> R.string.night_hardly_heard
                else -> R.string.night_never_heard
            }
        ),
        fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("night_not_heard")
    )
    if (waiting?.isPlanned == false) OldNightsAction(ear, waiting)
}

/** How well the AI knows the nights so far, and the way to change that. Nothing if it has heard all of them. */
@Composable
fun NightsSoFar(ear: EarController) {
    if (ear.state.collectAsState().value !is EarState.Ready) return
    val plan = ear.oldNights.collectAsState().value ?: return
    val nights = plan.nights
    if (nights.heard == nights.all) return
    Column(Modifier.testTag("nights_so_far"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingTitle(stringResource(R.string.nights_so_far))
        LabelValueRow(stringResource(R.string.nights_heard), nights.heard.toString())
        LabelValueRow(stringResource(R.string.nights_audible), nights.waiting.toString())
        LabelValueRow(stringResource(R.string.nights_left), nights.left.toString())
        if (nights.waiting > 0) OldNightsAction(ear, plan)
        SettingText(
            listOfNotNull(
                if (nights.waiting == 0 || plan.isPlanned) null
                else if (plan.minutesLeft != null) stringResource(R.string.old_nights_duration, roughly(plan.minutesLeft))
                // Nobody knows how fast this phone is while it charges. It is several times slower than while somebody uses it
                else stringResource(R.string.old_nights_effort, formatDuration(nights.recordedSeconds)),
                if (nights.left > 0) stringResource(R.string.only_whole_nights) else null
            ).joinToString(" ").withWholeNumbers()
        )
    }
}

/** Starts it, or says how far it is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OldNightsAction(ear: EarController, plan: OldNightsPlan) {
    val progress by OldNightsJob.progress.collectAsState()
    if (!plan.isPlanned) FilledTonalButton(onClick = ear::listenToOldNights, modifier = Modifier.testTag("old_nights_button")) { Text(stringResource(R.string.old_nights_button)) }
    else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            oldNightsText(plan, progress),
            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.CenterVertically).testTag("old_nights_progress")
        )
        TextButton(onClick = ear::stopListening, modifier = Modifier.testTag("old_nights_stop")) { Text(stringResource(R.string.stop)) }
    }
}

/** For the dashboard, as long as the AI is busy with older nights or waits for the charger. */
@Composable
fun OldNightsLine(ear: EarController) {
    val plan = ear.oldNights.collectAsState().value ?: return
    val progress by OldNightsJob.progress.collectAsState()
    // So it says the same when it has to wait, and is gone when nothing is left
    LaunchedEffect(progress?.nights, progress?.percent) { ear.lookForOldNights() }
    Column(Modifier.testTag("old_nights_line"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingText(oldNightsText(plan, progress))
        LinearProgressIndicator(progress = { (progress?.percent ?: plan.percent) / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

/** How far it is, and what it waits for. How long it still takes is only said after that was measured. */
@Composable
private fun oldNightsText(plan: OldNightsPlan, progress: OldNightsProgress?): String {
    if (progress == null) return if (plan.percent == 0) stringResource(R.string.old_nights_will_start) else stringResource(R.string.old_nights_waiting, plan.percent)
    val left = progress.minutesLeft ?: return stringResource(R.string.old_nights_progress, progress.percent)
    return stringResource(R.string.old_nights_progress_left, progress.percent, roughly(left)).withWholeNumbers()
}

/** Nobody can know it to the minute. */
@Composable
private fun roughly(minutes: Int): String {
    val step = if (minutes < 10) 1 else if (minutes < 60) 5 else if (minutes < 180) 15 else 30
    return formatDuration((minutes + step / 2) / step * step * 60.0)
}
