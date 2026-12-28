package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.LiveTraceRecorder
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.data.usesHearingScale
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
                BigButton("STOP", "dashboard_stop_button", MaterialTheme.colorScheme.error, viewModel::stopServiceDetection)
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
        Text("Snore Detector", fontSize = 22.sp, color = colors.onBackground, modifier = Modifier.align(Alignment.CenterVertically))
        if (isRunning) {
            val (label, background, foreground) = when {
                isSilent -> Triple("No sound", colors.error, colors.onError)
                isSnoring -> Triple("Snoring", colors.errorContainer, colors.onErrorContainer)
                isPaused -> Triple("Paused for media", colors.tertiaryContainer, colors.onTertiaryContainer)
                else -> Triple("Monitoring", colors.primaryContainer, colors.onPrimaryContainer)
            }
            Text(
                text = label,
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
    val reading by SnoreDetectionService.liveReading.collectAsState()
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
                        text = reading?.let { "dB, room ${it.roomDb.roundToInt()} dB" } ?: "Starting",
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
        Figure(formatDuration(seconds.toDouble()), "monitored")
        Figure(snores.toString(), if (snores == 1) "snore" else "snores")
        Figure(episodes.toString(), if (episodes == 1) "episode" else "episodes")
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
        text = if (isFallback) "$configured is not available. Recording with: $active" else "Recording with: $active",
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
            SettingTitle("The microphone delivers no sound")
            SettingText("Another app may be using it, or the microphone is blocked in Android's quick settings. The app keeps trying.")
        }
    } else if (isPaused) {
        SettingCard("media_pause_card") {
            SettingTitle("Paused while media plays")
            SettingText("Detection goes on when the music or video ends. If you sleep with steady sounds such as rain, switch the pause off: the app gets used to them.")
            TextButton(
                onClick = { viewModel.updateIgnoreDuringMediaPlayback(false) },
                modifier = Modifier.testTag("keep_listening_button")
            ) { Text("Listen all the time") }
        }
    }
}

@Composable
private fun LiveSession(viewModel: SnoreViewModel) {
    val config by viewModel.detection.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LiveDetection(config)
        LiveChart(config)
    }
}

/** The last two minutes: the loudness, and below it a dot per sound for the other two criteria. */
@Composable
private fun LiveChart(config: DetectionConfig) {
    val trace by SnoreDetectionService.liveTrace.collectAsState()
    val now = trace.levels.lastOrNull()?.timeMillis ?: return
    val minute = 60_000L
    val data = ChartData(trace.sounds, now - LiveTraceRecorder.SECONDS * 1000L..now, config)
    SettingCard("live_chart") {
        SettingTitle("Last two minutes")
        LevelPanel(trace.levels, data, height = 96.dp)
        CriterionPanel(Criterion.LIKENESS, data, height = 48.dp)
        CriterionPanel(Criterion.REPETITION, data, height = 48.dp)
        TimeAxis(
            data.window,
            format = { if (it == now) "now" else "${(now - it) / minute} min ago" },
            ticks = { listOf(now - minute, now) }
        )
        SettingText("Every dot is a sound. It turns red when it reaches all three dashed lines.")
    }
}

/** Isolated from the rest of the screen, because it changes several times per second. */
@Composable
private fun LiveDetection(config: DetectionConfig) {
    val reading by SnoreDetectionService.liveReading.collectAsState()
    DetectionCard(reading, config)
}

@Composable
private fun StartSection(viewModel: SnoreViewModel) {
    val microphone by viewModel.selectedAudioInputName.collectAsState()
    val config by viewModel.detection.collectAsState()
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton("START MONITORING", "dashboard_start_button", MaterialTheme.colorScheme.primary, viewModel::startServiceDetection)
        Text(
            text = "${microphone.ifBlank { "Phone microphone" }}, " +
                (DetectionPreset.of(config)?.let { "${it.label.lowercase()} detection" } ?: "your own detection settings"),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** What most people open the app for in the morning. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LastNight(viewModel: SnoreViewModel, onOpenHistory: () -> Unit) {
    val nights by viewModel.nights.collectAsState()
    val history by viewModel.history.collectAsState()
    val night = nights.lastOrNull()
    SettingCard("last_night_card") {
        if (night == null) {
            SettingTitle("No nights yet")
            SettingText("Put the phone near your bed, connect it to power and start monitoring before you go to sleep. In the morning you'll see here how the night was.")
            return@SettingCard
        }
        SettingTitle(nightTitle(night))
        NightFigures(night)
        StrongEpisodes(night, history)
        GapNote(night, viewModel)
        // A night can have several sessions, but the longest one is the one people slept in
        val longest = history?.sessions?.mapNotNull { it.recorded }?.filter { it.id in night.sessionIds }?.maxByOrNull { it.monitoredMinutes }
        if (longest != null) NightChart(viewModel, longest)
        FlowRow {
            LoudestSnoreButton(viewModel, night, history)
            TextButton(
                onClick = {
                    viewModel.openSession(null)
                    onOpenHistory()
                },
                modifier = Modifier.testTag("open_history_button")
            ) { Text("All episodes") }
            if (longest?.usesHearingScale == true) {
                TextButton(
                    onClick = {
                        viewModel.openSession(longest.id)
                        onOpenHistory()
                    },
                    modifier = Modifier.testTag("open_last_timeline_button")
                ) { Text("Timeline") }
            }
        }
    }
}

/** Plays the recording that says most about the night. */
@Composable
private fun LoudestSnoreButton(viewModel: SnoreViewModel, night: NightSummary, history: History?) {
    val playingId by viewModel.playingEventId.collectAsState()
    val loudest = history?.sessions?.filter { it.recorded?.id in night.sessionIds }?.flatMap { it.events }
        ?.filter { it.audioFilePath != null }?.maxByOrNull { it.loudestDb } ?: return
    val isPlaying = playingId == loudest.id
    TextButton(onClick = { viewModel.togglePlayback(loudest) }, modifier = Modifier.testTag("play_loudest_button")) {
        Icon(if (isPlaying) AppIcons.Stop else Icons.Default.PlayArrow, contentDescription = null)
        Text(if (isPlaying) "Stop" else "Loudest snore")
    }
}

/** A night in which the app could not listen looks quieter than it was. */
@Composable
private fun GapNote(night: NightSummary, viewModel: SnoreViewModel) {
    val note = gapNote(night.mediaGapMinutes, night.microphoneGapMinutes) ?: return
    val pausesForMedia = viewModel.detection.collectAsState().value.ignoreDuringMediaPlayback
    Text(note, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("gap_note"))
    if (night.mediaGapMinutes >= MIN_GAP_MINUTES && pausesForMedia) {
        SettingText("If you sleep with steady sounds such as rain, switch the pause off: the app gets used to them.")
        TextButton(onClick = { viewModel.updateIgnoreDuringMediaPlayback(false) }) { Text("Listen all the time") }
    }
}

/** When it was loud during the night. The timeline in History shows the rest. */
@Composable
private fun NightChart(viewModel: SnoreViewModel, session: MonitoringSession) {
    val trace by produceState<Trace?>(null, session.id, session.endTime) { value = viewModel.loadTrace(session.id) }
    val sounds = trace?.points?.takeIf { it.isNotEmpty() } ?: return
    val config = remember(session) { parseDetectionSnapshot(session.detectionSettings) } ?: return
    val window = session.startTime..maxOf(session.endTime, sounds.last().endMillis)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    CriterionPanel(
        Criterion.LOUDNESS, ChartData(sounds, window, config, gaps = trace?.gaps().orEmpty().map { it.first }), height = 72.dp,
        title = "Sounds, in dB above the room"
    )
    TimeAxis(window, format = { time.format(Date(it)) })
    ChartLegend(hasGaps = trace?.gaps()?.isNotEmpty() == true)
}

fun nightTitle(night: NightSummary): String {
    val today = NightStats.nightEpochDay(System.currentTimeMillis())
    // During the day, the last night is the one that began yesterday evening
    if (today - night.epochDay in 0..1) return "Last night"
    val format = DateFormat.getDateInstance(DateFormat.MEDIUM).apply { timeZone = TimeZone.getTimeZone("UTC") }
    return "Night of ${format.format(Date(NightStats.epochDayToUtcMillis(night.epochDay)))}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NightFigures(night: NightSummary) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Figure(formatDuration(night.totalSnoreMinutes * 60), "snoring")
        if (night.monitoredMinutes > 0) Figure(formatDuration(night.monitoredMinutes * 60), "monitored")
        night.score?.let { Figure(it.toString(), "snore score") }
    }
}

@Composable
private fun StrongEpisodes(night: NightSummary, history: History?) {
    val grades = history?.sessions?.filter { it.recorded?.id in night.sessionIds }
        ?.flatMap { it.events }?.mapNotNull { history.intensities[it.id]?.grade }.orEmpty()
    SettingText(
        if (night.snoreEventCount == 0) "No snoring was detected."
        else (listOf(count(night.snoreEventCount, "episode")) + strongCounts(grades)).joinToString(", ")
    )
}

/** For example "2 very strong", for the grades that are worth a look. */
fun strongCounts(grades: List<IntensityGrade>): List<String> =
    listOf(IntensityGrade.VERY_STRONG, IntensityGrade.STRONG).mapNotNull { grade ->
        grades.count { it == grade }.takeIf { it > 0 }?.let { "$it ${grade.label.lowercase()}" }
    }
