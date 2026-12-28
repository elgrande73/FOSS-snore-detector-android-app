package com.aistudio.snoredetector.afkwd.ui

import android.content.Context
import android.content.res.Resources
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import java.text.DateFormat
import java.util.Date

/**
 * A night in History: the same numbers as on the dashboard, and a strip that shows it from start to
 * end. A tap shows or hides its entries.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NightHeader(
    night: HistoryNight,
    isOpen: Boolean,
    showDivider: Boolean,
    intensities: Map<Int, SnoreIntensity>,
    isRunning: Boolean,
    onToggle: () -> Unit,
    /** Null if nobody knows what was heard in it. */
    onOpenTimeline: (() -> Unit)?,
    /** Null unless entries are being selected. */
    isSelected: Boolean? = null,
    /** What is still being recorded has to stay. */
    canBeSelected: Boolean = true,
    onSelect: () -> Unit = {},
    onStartSelecting: () -> Unit = {}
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    onClickLabel = if (isSelected == null) toggleLabel else stringResource(R.string.select_night),
                    onLongClick = if (isSelected == null && canBeSelected) onStartSelecting else null,
                    onLongClickLabel = stringResource(R.string.select_night),
                    onClick = if (isSelected == null) onToggle else if (canBeSelected) onSelect else ({})
                )
        ) {
            Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(historyTitle(context, night), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                for (line in nightLines(context, resources, night, intensities, isRunning)) SettingText(line)
                night.summary?.let { gapNote(resources, it) }?.let {
                    Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                }
                NightStrip(night, Modifier.padding(top = 4.dp))
            }
            if (isSelected != null) Checkbox(checked = isSelected, onCheckedChange = { onSelect() }, enabled = canBeSelected, modifier = Modifier.testTag("select_night_$start"))
            IconButton(onClick = onToggle, modifier = Modifier.testTag("toggle_night_$start")) {
                Icon(if (isOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = toggleLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (isOpen && isSelected == null && onOpenTimeline != null) {
            EntryActions(Triple(stringResource(R.string.timeline), "open_timeline_${night.sessions.last { it.recorded != null }.recorded!!.id}", onOpenTimeline))
        }
    }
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
            else -> resources.getString(R.string.snoring_and_without, durations.snoring, durations.quiet)
        },
        if (events.isEmpty()) null else episodesAndScore(resources, night, intensities)
    )
}

/** For example "8 episodes, 2 strong, snore score 13". */
private fun episodesAndScore(resources: Resources, night: HistoryNight, intensities: Map<Int, SnoreIntensity>): String =
    episodeCounts(resources, night, intensities) + night.summary?.score?.let { ", ${resources.getString(R.string.figure_score)} $it" }.orEmpty()

fun episodeCounts(resources: Resources, night: HistoryNight, intensities: Map<Int, SnoreIntensity>): String = night.events.let { events ->
    (listOf(resources.count(R.plurals.episode_count, events.size)) + strongCounts(resources, events.mapNotNull { intensities[it.id]?.grade })).joinToString(", ")
}

/** The whole night at a glance: snoring in red, and nothing where the app did not listen. */
@Composable
private fun NightStrip(night: HistoryNight, modifier: Modifier = Modifier) {
    val snoring = MaterialTheme.colorScheme.error
    val quiet = MaterialTheme.colorScheme.outlineVariant
    Canvas(
        modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .testTag("night_strip")
    ) {
        val start = night.entries.first().startMillis
        val length = (night.entries.last().endMillis - start).coerceAtLeast(1)
        fun draw(entry: NightEntry, color: Color, shortest: Float) {
            val x = (entry.startMillis - start).toFloat() / length * size.width
            drawRect(color, Offset(x, 0f), Size(((entry.endMillis - entry.startMillis).toFloat() / length * size.width).coerceAtLeast(shortest), size.height))
        }
        for (entry in night.entries) if (entry is NightEntry.Quiet) draw(entry, quiet, 0f)
        // On top, because a short episode in a long night must still be seen
        for (entry in night.entries) if (entry is NightEntry.Snoring) draw(entry, snoring, 2.dp.toPx())
    }
}

/** Time without snoring. It is less important than the episodes around it, so it takes less room. A tap leads to its sounds. */
@Composable
fun QuietRow(
    entry: NightEntry.Quiet,
    /** Null if nobody knows what was heard then. */
    onOpen: (() -> Unit)?,
    isPlaying: Boolean = false,
    onPlay: () -> Unit = {},
    /** Null unless this was played last. */
    playPosition: State<Long?>? = null,
    onDrag: (Long) -> Unit = {},
    onMove: (Long) -> Unit = {}
) {
    val time = entryTime(entry)
    Column(Modifier.testTag("quiet_${entry.startMillis}")) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = onOpen != null, onClickLabel = stringResource(R.string.show_in_timeline)) { onOpen?.invoke() }
                .heightIn(min = 44.dp)
                .padding(start = 20.dp, end = 4.dp)
        ) {
            EntryTexts(time, stringResource(R.string.without_snoring, formatDuration(entry.seconds)), MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
            if (entry.sound != null && onOpen != null) IconButton(onClick = onPlay, modifier = Modifier.testTag("play_quiet_${entry.startMillis}")) {
                Icon(
                    if (isPlaying) AppIcons.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) stringResource(R.string.pause) else stringResource(R.string.play_recording_of, time),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            if (onOpen != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
        }
        if (entry.sound != null && playPosition != null) Column(Modifier.padding(start = 20.dp, end = 16.dp)) {
            EntryPlayer(entry.sound.startMillis..entry.sound.endMillis, playPosition, isPlaying, onDrag, onMove)
        }
    }
}

/** Time in which the app did not listen, and why. */
@Composable
fun NotMonitoredRow(entry: NightEntry.NotMonitored) {
    val length = formatDuration(entry.seconds)
    val text = when (entry.reason) {
        null -> stringResource(R.string.break_of, length)
        Gap.MEDIA -> stringResource(R.string.not_monitored_media, length)
        Gap.MICROPHONE -> stringResource(R.string.not_monitored_microphone, length)
        Gap.INTERRUPTED -> stringResource(R.string.not_monitored_interrupted, length)
    }
    val color = if (entry.reason == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .heightIn(min = 44.dp)
            .padding(start = 20.dp, end = 16.dp)
            .testTag("not_monitored_${entry.startMillis}")
    ) { EntryTexts(entryTime(entry), text, color) }
}

@Composable
private fun entryTime(entry: NightEntry): String = android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(Date(entry.startMillis))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryTexts(time: String, text: String, color: Color, modifier: Modifier = Modifier) {
    FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(time, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.align(Alignment.CenterVertically))
        Text(text, fontSize = 13.sp, color = color, modifier = Modifier.align(Alignment.CenterVertically))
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
