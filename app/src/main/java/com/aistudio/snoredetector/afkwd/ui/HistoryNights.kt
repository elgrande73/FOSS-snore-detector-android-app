package com.aistudio.snoredetector.afkwd.ui

import android.content.Context
import android.content.res.Resources
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** A night in History: the same numbers as on the dashboard, and a small chart. A tap opens or closes it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NightHeader(
    night: HistoryNight,
    /** See [loadTrace]. */
    trace: NightTrace?,
    isOpen: Boolean,
    showDivider: Boolean,
    intensities: Map<Int, SnoreIntensity>,
    isRunning: Boolean,
    onToggle: () -> Unit,
    /** Null if nobody knows what was heard in it, or if there is another way to it. */
    onAnalyse: (() -> Unit)? = null,
    /** Null unless entries are being selected. */
    isSelected: Boolean? = null,
    /** What is still being recorded has to stay. */
    canBeSelected: Boolean = true,
    onSelect: () -> Unit = {},
    onStartSelecting: () -> Unit = {},
    hasGlance: Boolean = true
) {
    val context = LocalContext.current
    val resources = currentResources()
    val start = night.sessions.first().startMillis
    val toggleLabel = stringResource(if (isOpen) R.string.hide_entries else R.string.show_entries)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("night_$start")
    ) {
        if (showDivider) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    onClickLabel = if (isSelected == null) toggleLabel else stringResource(R.string.select_night),
                    onLongClick = if (isSelected == null && canBeSelected) onStartSelecting else null,
                    onLongClickLabel = stringResource(R.string.select_night),
                    onClick = if (isSelected == null) onToggle else if (canBeSelected) onSelect else ({})
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(historyTitle(context, night), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    for (line in nightLines(context, resources, night, intensities, isRunning)) SettingText(line)
                    LongGaps(night)
                    if (night.tracedSessions.isNotEmpty()) RoomText(trace?.room, isShort = !isOpen)
                    if (isOpen && !isRunning) JudgedByClassic(night)
                }
                if (isSelected != null) Checkbox(checked = isSelected, onCheckedChange = { onSelect() }, enabled = canBeSelected, modifier = Modifier.testTag("select_night_$start"))
                IconButton(onClick = onToggle, modifier = Modifier.testTag("toggle_night_$start")) {
                    Icon(if (isOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = toggleLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (hasGlance) NightGlance(night, trace?.points.orEmpty(), Modifier.padding(vertical = 4.dp))
        }
        if (isOpen && isSelected == null && onAnalyse != null) {
            EntryActions(Triple(stringResource(R.string.analysis), "open_analysis_${night.sessions.last { it.recorded != null }.recorded!!.id}", onAnalyse))
        }
    }
}

/** For nights that the AI has not heard although it has a say. */
@Composable
fun JudgedByClassic(night: HistoryNight) {
    if (night.summary?.lacksNetwork == true) SettingText(stringResource(R.string.judged_by_classic), Modifier.testTag("night_by_classic"))
}

/** "Last night", or its date. */
fun historyTitle(context: Context, night: HistoryNight): String {
    val summary = night.summary
    if (summary != null && isLastNight(summary)) return context.getString(R.string.last_night)
    val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY or DateUtils.FORMAT_ABBREV_MONTH
    // After midnight, it is still the night of the day before
    return if (summary == null || !summary.isAtNight) DateUtils.formatDateTime(context, night.sessions.first().startMillis, flags)
    else DateUtils.formatDateRange(context, java.util.Formatter(), summary.epochDay * DateUtils.DAY_IN_MILLIS, summary.epochDay * DateUtils.DAY_IN_MILLIS, flags, "UTC").toString()
}

/** What the dashboard says about a night, in lines. Its time with snoring and without add up to what was monitored. */
fun nightLines(context: Context, resources: Resources, night: HistoryNight, intensities: Map<Int, SnoreIntensity>, isRunning: Boolean = false): List<String> {
    val times = nightTimes(context, night.sessions.first().startMillis, night.sessions.maxOf { it.endMillis }, night.summary?.breakMinutes ?: 0.0)
    val durations = NightDurations.of(night)
    val events = night.events
    return listOfNotNull(
        (if (night.isComplete) resources.getString(R.string.span_monitored, times, durations.monitored) else times)
            .let { if (isRunning) resources.getString(R.string.still_running, it) else it },
        when {
            !night.isComplete -> resources.getString(R.string.of_snoring, durations.snoring)
            // The microphone gave no sound, which is another matter
            night.monitoredSeconds == 0.0 -> null
            events.isEmpty() -> resources.getString(R.string.no_snoring_detected)
            else -> resources.getString(R.string.snoring_and_without, durations.snoring, snoringShare(resources, night), durations.quiet)
        },
        if (events.isEmpty()) null else episodesAndScore(resources, night, intensities)
    ).map { it.withWholeNumbers() }
}

/** For example "Up to 8 min at a stretch, 2 strong episodes, snore score 13". */
private fun episodesAndScore(resources: Resources, night: HistoryNight, intensities: Map<Int, SnoreIntensity>): String =
    (episodesInWords(resources, night, intensities) + listOfNotNull(night.summary?.score?.let { "${resources.getString(R.string.figure_score)} $it" }))
        .joinToString(", ").replaceFirstChar { it.titlecase(Locale.getDefault()) }

/**
 * What the snoring of a night was like: "12% of the time, up to 8 min at a stretch, 2 strong episodes". How
 * many episodes there were is no part of it, see CONCEPT.md.
 */
fun snoringInWords(resources: Resources, night: HistoryNight, intensities: Map<Int, SnoreIntensity>): String = (
    listOfNotNull(if (night.isComplete) resources.getString(R.string.share_of_time, snoringShare(resources, night)) else null) + episodesInWords(resources, night, intensities)
    ).joinToString(", ").replaceFirstChar { it.titlecase(Locale.getDefault()) }.withWholeNumbers()

private fun episodesInWords(resources: Resources, night: HistoryNight, intensities: Map<Int, SnoreIntensity>): List<String> {
    val longest = night.entries.maxOf { if (it is NightEntry.Snoring) it.seconds else 0.0 }
    val grades = night.events.mapNotNull { intensities[it.id]?.grade }
    val veryStrong = grades.count { it == IntensityGrade.VERY_STRONG }
    val strong = grades.count { it == IntensityGrade.STRONG }
    return listOfNotNull(
        resources.getString(R.string.longest_stretch, formatDuration(longest)),
        when {
            veryStrong > 0 && strong > 0 -> resources.getString(R.string.very_strong_and, veryStrong, resources.count(R.plurals.strong_episode_count, strong))
            veryStrong > 0 -> resources.count(R.plurals.very_strong_episode_count, veryStrong)
            strong > 0 -> resources.count(R.plurals.strong_episode_count, strong)
            else -> null
        }
    )
}

/** How much of the monitored time was snoring. A little is not nothing. */
private fun snoringShare(resources: Resources, night: HistoryNight): String {
    val percent = 100 * night.snoringSeconds / night.monitoredSeconds
    return (if (percent < 1) "<" else "") + resources.getString(R.string.percent, percent.roundToInt().coerceAtLeast(1))
}

/** Time without snoring or without listening. It is less important than the episodes around it, so it takes less room. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SectionRow(
    entry: NightEntry,
    /** Shows it in the analysis. Null if nobody knows what was heard in this night. */
    onOpen: (() -> Unit)?,
    isPlaying: Boolean = false,
    onPlay: () -> Unit = {},
    /** Null unless this was played last. */
    playPosition: State<Long?>? = null,
    onDrag: (Long) -> Unit = {},
    onMove: (Long) -> Unit = {},
    /** Null unless entries are being selected. */
    isSelected: Boolean? = null,
    onSelect: () -> Unit = {},
    onStartSelecting: () -> Unit = {}
) {
    val time = entryTime(entry)
    val sound = (entry as? NightEntry.Quiet)?.sound
    val color = if (entry.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.testTag((if (entry is NightEntry.Quiet) "quiet_" else "not_monitored_") + entry.startMillis)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (isSelected == true) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .then(
                    if (isSelected != null && entry.canBeSelected) Modifier.toggleable(isSelected, role = Role.Checkbox) { onSelect() }.testTag("select_quiet_${entry.startMillis}")
                    else Modifier.combinedClickable(
                        enabled = onOpen != null, onClickLabel = stringResource(R.string.show_in_analysis),
                        onLongClick = onStartSelecting.takeIf { entry.canBeSelected }, onLongClickLabel = stringResource(R.string.select)
                    ) { onOpen?.invoke() }
                )
                .heightIn(min = 44.dp)
                .padding(start = 20.dp, end = 4.dp)
        ) {
            EntryTexts(time, entryText(currentResources(), entry), color, Modifier.weight(1f), swatch = NightColor.NOT_MONITORED.takeIf { entry is NightEntry.NotMonitored })
            if (sound != null && onOpen != null) IconButton(onClick = onPlay, modifier = Modifier.testTag("play_quiet_${entry.startMillis}")) {
                Icon(
                    if (isPlaying) AppIcons.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) stringResource(R.string.pause) else stringResource(R.string.play_recording_of, time),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            if (onOpen != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
            // Below those of the episodes
            if (isSelected != null && entry.canBeSelected) Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp, end = 60.dp))
        }
        if (sound != null && playPosition != null) Column(Modifier.padding(start = 20.dp, end = 16.dp)) {
            EntryPlayer(sound.startMillis..sound.endMillis, playPosition, isPlaying, onDrag, onMove)
        }
    }
}

@Composable
private fun entryTime(entry: NightEntry): String = android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(Date(entry.startMillis))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryTexts(time: String, text: String, color: Color, modifier: Modifier = Modifier, swatch: NightColor? = null) {
    FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(time, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.align(Alignment.CenterVertically))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.align(Alignment.CenterVertically)) {
            // As in the legend of the chart
            if (swatch != null) NightSwatch(swatch, Modifier.padding(top = 4.dp))
            Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = color)
        }
    }
}

/** While entries are being selected, for one session of a night with a break. */
@Composable
fun SessionRow(session: SnoreSession, isSelected: Boolean, isRunning: Boolean, onSelect: () -> Unit) {
    val time = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            // What is still being recorded has to stay
            .toggleable(isSelected, enabled = !isRunning, role = Role.Checkbox) { onSelect() }
            .heightIn(min = 48.dp)
            .testTag("select_session_${session.startMillis}")
    ) {
        Text(
            stringResource(R.string.whole_session, listOf(session.startMillis, session.endMillis).map { time.format(Date(it)) }.distinct().joinToString(" – ")),
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)
        )
        Checkbox(checked = isSelected, onCheckedChange = null, enabled = !isRunning, modifier = Modifier.padding(end = 62.dp))
    }
}
