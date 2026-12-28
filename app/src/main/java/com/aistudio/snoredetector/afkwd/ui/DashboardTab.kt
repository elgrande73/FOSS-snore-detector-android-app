package com.aistudio.snoredetector.afkwd.ui

import android.content.Context
import android.content.res.Resources
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.LiveTraceRecorder
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.BREATH_SECONDS
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Starts and stops monitoring. In between it shows what the app hears, and afterwards how the night was. */
@Composable
fun DashboardTab(viewModel: SnoreViewModel, onOpenHistory: () -> Unit = {}) {
    val isRunning by SnoreDetectionService.isServiceRunning.collectAsState()
    val error by SnoreDetectionService.serviceError.collectAsState()
    val reliability = rememberMonitoringReliabilityState()
    val context = LocalContext.current

    LaunchedEffect(error) { error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("dashboard"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "header") { DashboardHeader(isRunning) }
        if (isRunning) {
            item(key = "dial") { DecibelDial() }
            item(key = "progress") { SessionProgressRow() }
            item(key = "stop") {
                BigButton(stringResource(R.string.stop_button), "dashboard_stop_button", MaterialTheme.colorScheme.error, viewModel::stopServiceDetection)
            }
            item(key = "microphone_in_use") { MicrophoneInUse() }
            item(key = "not_listening") { NotListening(viewModel) }
            item(key = "live") { LiveSession(viewModel) }
        } else {
            if (reliability.hasBanner) item(key = "reliability") { MonitoringReliabilityBanner(reliability) }
            item(key = "start") { StartSection(viewModel) }
            item(key = "last_night") { LastNight(viewModel, onOpenHistory) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DashboardHeader(isRunning: Boolean) {
    val isSnoring by SnoreDetectionService.isCurrentlySnoring.collectAsState()
    val isPaused by SnoreDetectionService.isDetectionSuspendedForMedia.collectAsState()
    val isSilent by SnoreDetectionService.isMicrophoneSilent.collectAsState()
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(stringResource(R.string.app_name), fontSize = 22.sp, color = colors.onBackground, modifier = Modifier.align(Alignment.CenterVertically))
        if (isRunning) {
            val (label, background, foreground) = when {
                isSilent -> Triple(R.string.status_no_sound, colors.error, colors.onError)
                isSnoring -> Triple(R.string.status_snoring, colors.errorContainer, colors.onErrorContainer)
                isPaused -> Triple(R.string.status_paused, colors.tertiaryContainer, colors.onTertiaryContainer)
                else -> Triple(R.string.status_monitoring, colors.primaryContainer, colors.onPrimaryContainer)
            }
            Text(
                text = stringResource(label),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = foreground,
                modifier = Modifier
                    .clip(RoundedCornerShape(32.dp))
                    .background(background)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("dashboard_status")
            )
        }
    }
}

@Composable
private fun BigButton(text: String, testTag: String, color: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = contentColorFor(color)),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(testTag)
    ) { Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
}

/** Isolated from the rest of the screen, because it changes 15 times per second. */
@Composable
private fun DecibelDial() {
    val reading by SnoreDetectionService.liveReading.collectAsStateWithLifecycle()
    val isSnoring by SnoreDetectionService.isCurrentlySnoring.collectAsState()
    val colors = MaterialTheme.colorScheme
    // Smaller in landscape and on cover screens, so that the button below it stays in reach
    val size = LocalConfiguration.current.let { minOf(it.screenWidthDp * 0.55f, it.screenHeightDp * 0.35f) }.coerceIn(150f, 220f).dp

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier
                .size(size)
                .testTag("decibel_dial"),
            shape = CircleShape,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.outlineVariant)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Canvas(modifier = Modifier.size(size - 50.dp)) {
                    // From 20 dB, quieter than any bedroom, to 90 dB
                    fun angle(db: Float) = ((db - 20f) / 70f).coerceIn(0f, 1f) * 270f
                    fun arc(color: Color, from: Float, sweep: Float, width: Float, cap: StrokeCap) =
                        drawArc(color, 135f + from, sweep, useCenter = false, style = Stroke(width.dp.toPx(), cap = cap))
                    arc(colors.surfaceVariant, 0f, 270f, 10f, StrokeCap.Round)
                    reading?.let {
                        if (angle(it.db) > 0f) arc(if (isSnoring) colors.error else colors.primary, 0f, angle(it.db), 11f, StrokeCap.Round)
                        // The room, as a mark that everything louder has to pass
                        arc(colors.onSurface, angle(it.roomDb) - 1.5f, 3f, 18f, StrokeCap.Butt)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = reading?.db?.roundToInt()?.toString() ?: "–",
                        fontSize = cappedSp(48f, maxScale = 1.3f),
                        fontWeight = FontWeight.Black,
                        color = colors.onSurface
                    )
                    Text(
                        text = reading?.let { stringResource(R.string.dial_room, it.roomDb.roundToInt()) } ?: stringResource(R.string.starting),
                        fontSize = cappedSp(13f, maxScale = if (size < 200.dp) 1f else 1.3f),
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionProgressRow() {
    val start by SnoreDetectionService.sessionStartTime.collectAsState()
    val snores by SnoreDetectionService.sessionSnoreCount.collectAsState()
    val episodes by SnoreDetectionService.sessionEventCount.collectAsState()
    val seconds by produceState(0L, start) {
        while (start > 0L) {
            value = (System.currentTimeMillis() - start) / 1000
            delay(1000)
        }
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Figure(formatDuration(seconds.toDouble()), stringResource(R.string.figure_monitored))
        Figure(snores.toString(), pluralStringResource(R.plurals.figure_snores, snores))
        Figure(episodes.toString(), pluralStringResource(R.plurals.figure_episodes, episodes))
    }
}

/** A number that matters, with what it stands for. */
@Composable
private fun Figure(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Says which microphone records. Stands out if it isn't the chosen one. */
@Composable
private fun MicrophoneInUse() {
    val active by SnoreDetectionService.activeInputDeviceName.collectAsState()
    val configured by SnoreDetectionService.configuredInputDeviceName.collectAsState()
    val isFallback by SnoreDetectionService.isFallbackActive.collectAsState()
    Text(
        text = if (isFallback) {
            stringResource(R.string.microphone_fallback, microphoneName(configured), microphoneName(active))
        } else {
            stringResource(R.string.recording_with, microphoneName(active))
        },
        fontSize = 13.sp,
        fontWeight = if (isFallback) FontWeight.Bold else FontWeight.Normal,
        color = if (isFallback) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("dashboard_microphone")
    )
}

/** Explains why nothing is detected at the moment, if that is so. */
@Composable
private fun NotListening(viewModel: SnoreViewModel) {
    val isSilent by SnoreDetectionService.isMicrophoneSilent.collectAsState()
    val isPaused by SnoreDetectionService.isDetectionSuspendedForMedia.collectAsState()
    if (isSilent) {
        SettingCard("microphone_silent_card") {
            SettingTitle(stringResource(R.string.microphone_silent_title))
            SettingText(stringResource(R.string.microphone_silent_text))
        }
    } else if (isPaused) {
        SettingCard("media_pause_card") {
            SettingTitle(stringResource(R.string.media_pause_title))
            SettingText(stringResource(R.string.media_pause_text))
            TextButton(
                onClick = { viewModel.updateIgnoreDuringMediaPlayback(false) },
                modifier = Modifier.testTag("keep_listening_button")
            ) { Text(stringResource(R.string.listen_all_the_time)) }
        }
    }
}

@Composable
private fun LiveSession(viewModel: SnoreViewModel) {
    val config by viewModel.detection.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LastSound(config)
        LiveChart(config)
    }
}

/** The last two minutes: the loudness, and below it a dot per sound for the other two criteria. */
@Composable
private fun LiveChart(config: DetectionConfig) {
    val trace by SnoreDetectionService.liveTrace.collectAsStateWithLifecycle()
    val now = trace.levels.lastOrNull()?.timeMillis ?: return
    val minute = 60_000L
    val resources = currentResources()
    val data = ChartData(trace.sounds, now - LiveTraceRecorder.SECONDS * 1000L..now, config)
    SettingCard("live_chart") {
        SettingTitle(stringResource(R.string.last_two_minutes))
        LevelPanel(trace.levels, data, height = 96.dp)
        CriterionPanel(Criterion.LIKENESS, data, height = 48.dp)
        CriterionPanel(Criterion.REPETITION, data, height = 48.dp)
        TimeAxis(
            data.window,
            format = { if (it == now) resources.getString(R.string.now) else resources.getString(R.string.minutes_ago, ((now - it) / minute).toInt()) },
            ticks = { listOf(now - minute, now) }
        )
        SettingText(stringResource(R.string.live_chart_text))
    }
}

@Composable
private fun LastSound(config: DetectionConfig) {
    val reading by SnoreDetectionService.liveReading.collectAsStateWithLifecycle()
    val sound = reading?.lastSound
    val isSeriesOver = sound != null && reading!!.timeMillis - sound.startMillis > BREATH_SECONDS * 1000L
    LastSoundCard(sound, isSeriesOver, config)
}

@Composable
private fun StartSection(viewModel: SnoreViewModel) {
    val microphone by viewModel.selectedAudioInputName.collectAsState()
    val config by viewModel.detection.collectAsState()
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(stringResource(R.string.start_monitoring_button), "dashboard_start_button", MaterialTheme.colorScheme.primary, viewModel::startServiceDetection)
        Text(
            text = stringResource(
                R.string.start_summary, microphoneName(microphone),
                stringResource(DetectionPreset.of(config)?.label ?: R.string.own_values).afterColon()
            ),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** What most people open the app for in the morning. Says the same as the newest night in History, because it is the same. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LastNight(viewModel: SnoreViewModel, onOpenHistory: () -> Unit) {
    // Takes a moment after a year of nights
    val history = viewModel.history.collectAsState().value ?: return
    val night = history.nights.firstOrNull { it.summary != null }
    SettingCard("last_night_card") {
        if (night == null) {
            SettingTitle(stringResource(R.string.no_nights_title))
            SettingText(stringResource(R.string.no_nights_text))
            return@SettingCard
        }
        val summary = night.summary!!
        SettingTitle(nightTitle(currentResources(), summary))
        SettingText(nightSpan(LocalContext.current, summary), Modifier.testTag("night_span"))
        NightFigures(night)
        val loaded = loadNight(viewModel, night.sessions)
        // Whoever got no sound from the microphone can't know whether there was snoring
        if (night.events.isNotEmpty()) SettingText(episodeCounts(currentResources(), night, history.intensities), Modifier.testTag("night_episodes"))
        else if (night.monitoredSeconds > 0) NoSnoring(loaded, viewModel)
        GapNote(summary, viewModel)
        // The plots need no recording: every sound is noted with its values
        val trace = loaded?.trace
        var tried by remember(night.key) { mutableStateOf<DetectionConfig?>(null) }
        if (trace != null) {
            val config = tried
            if (config == null) NightChart(viewModel, trace, loaded.sound) else LastNightTryOut(viewModel, night.key, trace, loaded.sound, config, onTry = { tried = it })
        }
        FlowRow {
            TextButton(
                onClick = {
                    viewModel.closeTimeline()
                    onOpenHistory()
                },
                modifier = Modifier.testTag("open_history_button")
            ) { Text(stringResource(R.string.tab_history)) }
            if (trace != null) {
                TextButton(
                    onClick = {
                        viewModel.openTimeline(summary.sessionIds)
                        onOpenHistory()
                    },
                    modifier = Modifier.testTag("open_last_timeline_button")
                ) { Text(stringResource(R.string.timeline)) }
                val current by viewModel.detection.collectAsState()
                if (tried == null) TextButton(onClick = { tried = current }, modifier = Modifier.testTag("try_on_dashboard_button")) { Text(stringResource(R.string.try_button)) }
            }
        }
    }
}

/** The plots with a slider for each of them, right where the next measurement is started. */
@Composable
private fun ColumnScope.LastNightTryOut(viewModel: SnoreViewModel, key: String, night: NightTrace, sound: NightSound?, tried: DetectionConfig, onTry: (DetectionConfig?) -> Unit) {
    val current by viewModel.detection.collectAsState()
    val visible = rememberVisiblePart(key, night.limits)
    val line = rememberPlayLine(viewModel, sound, night.limits, showsValues = true, visible)
    val selected by remember(line, night) { derivedStateOf { line.soundIn(night.points) } }
    TryOut(viewModel, line, night, visible, selected, tried, current, isWide = false, panelHeight = 72.dp, onTry)
}

/** A night in which the app could not listen looks quieter than it was. */
@Composable
private fun GapNote(night: NightSummary, viewModel: SnoreViewModel) {
    val note = gapNote(currentResources(), night) ?: return
    val pausesForMedia = viewModel.detection.collectAsState().value.ignoreDuringMediaPlayback
    Text(note, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("gap_note"))
    if (night.mediaGapMinutes >= MIN_GAP_MINUTES && pausesForMedia) {
        SettingText(stringResource(R.string.steady_sounds_hint))
        TextButton(onClick = { viewModel.updateIgnoreDuringMediaPlayback(false) }) { Text(stringResource(R.string.listen_all_the_time)) }
    }
}

/** When it was loud during the night, and what can be heard of it. The timeline in History shows the rest. */
@Composable
private fun NightChart(viewModel: SnoreViewModel, night: NightTrace, sound: NightSound?) {
    val config = night.settings.lastOrNull()?.second ?: return
    val line = rememberPlayLine(viewModel, sound, night.limits, showsValues = false)
    CriterionPanel(
        Criterion.LOUDNESS, ChartData(night.points, night.limits, config, gaps = night.gaps, settings = night.settings, episodes = night.episodes), height = 72.dp,
        modifier = if (sound == null) Modifier else Modifier.movesPlayLine(line, night.limits),
        title = stringResource(R.string.sounds_above_room),
        line = line.takeIf { sound != null }
    )
    NightPlayer(
        viewModel, line, night.limits, rememberTimeFormat(0),
        axis = { TimeAxis(night.limits, rememberTimeFormat(night.limits.length)) }
    ) { sound?.let { LoudestSnoreButton(viewModel, it, night.points) } }
    ChartLegend(hasGaps = night.gaps.isNotEmpty(), hasRecordings = sound != null)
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

fun nightTitle(resources: Resources, night: NightSummary): String {
    if (!night.isAtNight) return resources.getString(R.string.last_session)
    if (isLastNight(night)) return resources.getString(R.string.last_night)
    val format = DateFormat.getDateInstance(DateFormat.MEDIUM).apply { timeZone = TimeZone.getTimeZone("UTC") }
    return resources.getString(R.string.night_of, format.format(Date(NightStats.epochDayToUtcMillis(night.epochDay))))
}

fun isLastNight(night: NightSummary): Boolean = night.isAtNight && NightStats.isLastNight(night.epochDay)

/** From when to when, and how long monitoring was switched off in between. The rest was monitored, or could not be. */
fun nightSpan(context: Context, night: NightSummary): String =
    if (night.isAtNight) nightTimes(context, night.startTime, night.endTime, night.breakMinutes)
    // The title of a nap doesn't say on which day it was
    else DateUtils.formatDateRange(context, night.startTime, night.endTime, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)
        .withBreak(context, night.breakMinutes)

fun nightTimes(context: Context, start: Long, end: Long, breakMinutes: Double): String {
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    return listOf(start, end).map { time.format(Date(it)) }.distinct().joinToString(" – ").withBreak(context, breakMinutes)
}

private fun String.withBreak(context: Context, minutes: Double) = if (minutes < 1) this else "$this, ${context.getString(R.string.break_of, formatDuration(minutes * 60))}"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NightFigures(night: HistoryNight) {
    val durations = NightDurations.of(night)
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Figure(durations.snoring, stringResource(R.string.figure_snoring))
        if (night.isComplete) Figure(durations.monitored, stringResource(R.string.figure_monitored))
        night.summary?.score?.let { Figure(it.toString(), stringResource(R.string.figure_score)) }
    }
}

/** Says that nothing was found, and how to find out whether that is right. */
@Composable
private fun NoSnoring(night: LoadedNight?, viewModel: SnoreViewModel) {
    val recording by viewModel.recording.collectAsState()
    val texts = ArrayList<Int>()
    texts += R.string.no_snoring_detected
    if (night?.trace != null) {
        texts += if (night.hasSounds) R.string.no_snoring_timeline else R.string.no_sounds
        if (recording.mode != RecordingMode.NIGHTS && night.sound?.isWholeNight != true) texts += R.string.no_snoring_record
    }
    SettingText(texts.map { stringResource(it) }.joinToString(" "), Modifier.testTag("no_snoring_text"))
}

/** For example "2 very strong", for the grades that are worth a look. */
fun strongCounts(resources: Resources, grades: List<IntensityGrade>): List<String> =
    listOf(IntensityGrade.VERY_STRONG to R.string.very_strong_count, IntensityGrade.STRONG to R.string.strong_count).mapNotNull { (grade, text) ->
        grades.count { it == grade }.takeIf { it > 0 }?.let { resources.getString(text, it) }
    }
