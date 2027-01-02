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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.LiveTraceRecorder
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.dsp.BREATH_SECONDS
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.service.AiInSession
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.EarController
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.roundToInt

/** Starts and stops monitoring. In between it shows what the app hears, and afterwards how the night was. */
@Composable
fun DashboardTab(viewModel: SnoreViewModel, onOpenHistory: () -> Unit = {}, onDoctor: () -> Unit = {}) {
    val isRunning by SnoreDetectionService.isServiceRunning.collectAsState()
    val pausedFor by SnoreDetectionService.pausedFor.collectAsState()
    val error by SnoreDetectionService.serviceError.collectAsState()
    val reliability = rememberMonitoringReliabilityState()
    val config by viewModel.detection.collectAsState()
    val ear by viewModel.ear.state.collectAsState()
    val lacksModel = config.listener.usesNetwork && ear !is EarState.Ready
    val oldNights by viewModel.ear.oldNights.collectAsState()
    val showsUpdateNote by viewModel.showsUpdateNote.collectAsState()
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
            val pause = pausedFor
            if (pause != null) item(key = "pause") { PauseCard(pause, viewModel) } else {
                item(key = "who_listens") { WhoListens(config.listener, lacksModel) }
                item(key = "microphone_in_use") { MicrophoneInUse() }
                item(key = "microphone_silent") { MicrophoneSilent() }
                item(key = "live") { LiveSession(viewModel) }
            }
            if (oldNights?.isPlanned == true) item(key = "old_nights") { OldNightsLine(viewModel.ear) }
        } else {
            // One thing at a time: the hint about the battery can wait, a night that was interrupted can't
            if (showsUpdateNote) item(key = "update_note") { UpdateNoteCard(viewModel::closeUpdateNote) }
            if (reliability.notice != null || (reliability.hasBanner && !showsUpdateNote)) item(key = "reliability") { MonitoringReliabilityBanner(reliability) }
            item(key = "start") { StartSection(viewModel) }
            if (lacksModel) item(key = "model") { ModelMissing(viewModel.ear) }
            if (oldNights?.isPlanned == true) item(key = "old_nights") { OldNightsLine(viewModel.ear) }
            item(key = "last_night") { LastNight(viewModel, onOpenHistory, onDoctor) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DashboardHeader(isRunning: Boolean) {
    val isSnoring by SnoreDetectionService.isCurrentlySnoring.collectAsState()
    val pausedFor by SnoreDetectionService.pausedFor.collectAsState()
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
                pausedFor != null -> Triple(pausedFor!!.pausedText, colors.tertiaryContainer, colors.onTertiaryContainer)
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
    val pausedFor by SnoreDetectionService.pausedFor.collectAsState()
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
                        text = reading?.let { stringResource(R.string.dial_room, it.roomDb.roundToInt()) } ?: stringResource(if (pausedFor != null) R.string.microphone_off else R.string.starting),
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
    val seconds by SnoreDetectionService.monitoredSeconds.collectAsState()
    val snores by SnoreDetectionService.sessionSnoreCount.collectAsState()
    val episodes by SnoreDetectionService.sessionEventCount.collectAsState()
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

/**
 * Who judges what is heard right now. The AI is only named while it really listens, and if it should but doesn't, this says
 * why.
 */
@Composable
private fun WhoListens(chosen: Listener, lacksModel: Boolean) {
    val ai by SnoreDetectionService.aiInSession.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingText(stringResource(if (ai == AiInSession.LISTENING) chosen.listens else R.string.classic_listens), Modifier.testTag("who_listens"))
        if (chosen.usesNetwork && (lacksModel || ai == AiInSession.FAILED)) Text(
            stringResource(if (lacksModel) R.string.model_gone else R.string.model_failed), fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("ai_not_listening")
        )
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

/** Explains why nothing is measured at the moment, and what comes next. */
@Composable
private fun PauseCard(reason: Gap, viewModel: SnoreViewModel) {
    SettingCard("pause_card") {
        SettingTitle(stringResource(reason.pausedText))
        SettingText(stringResource(if (reason == Gap.CALL) R.string.paused_call_text else R.string.paused_media_text))
        // During a call, the microphone is taken anyway
        if (reason == Gap.MEDIA) TextButton(
            onClick = { viewModel.updatePausesForMedia(false) },
            modifier = Modifier.testTag("keep_listening_button")
        ) { Text(stringResource(R.string.listen_all_the_time)) }
    }
}

/** Something is wrong with the microphone, if this appears. */
@Composable
private fun MicrophoneSilent() {
    val isSilent by SnoreDetectionService.isMicrophoneSilent.collectAsState()
    if (isSilent) SettingCard("microphone_silent_card") {
        SettingTitle(stringResource(R.string.microphone_silent_title))
        SettingText(stringResource(R.string.microphone_silent_text))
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
    val data = ChartData(trace.sounds, now - LiveTraceRecorder.SECONDS * 1000L..now, config, gaps = trace.gaps)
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
    // As it was then, because the sound can be some minutes old
    val roomDb = remember(sound?.startMillis) { reading?.roomDb ?: 0f }
    LastSoundCard(sound, isSeriesOver, config, roomDb)
}

@Composable
private fun StartSection(viewModel: SnoreViewModel) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(stringResource(R.string.start_monitoring_button), "dashboard_start_button", MaterialTheme.colorScheme.primary, viewModel::startServiceDetection)
        Text(startSummary(viewModel), textAlign = TextAlign.Center, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("start_summary"))
    }
}

/**
 * What is going to happen, for example "Classic with AI. Records the whole night." Whatever is not as usual is named too:
 * another preset and another microphone. Before the first night it also says for how long the recording is kept, because
 * nobody has chosen that.
 */
@Composable
private fun startSummary(viewModel: SnoreViewModel): String {
    val microphone by viewModel.selectedAudioInputName.collectAsState()
    val config by viewModel.detection.collectAsState()
    val ear by viewModel.ear.state.collectAsState()
    val recording by viewModel.recording.collectAsState()
    val keep by viewModel.keepRecordings.collectAsState()
    val history by viewModel.history.collectAsState()
    // Without its model, the AI has no say
    val judge = if (config.listener.usesNetwork && ear !is EarState.Ready) config.copy(listener = Listener.CLASSIC) else config
    val name = if (DetectionPreset.of(judge) == DetectionPreset.BALANCED) stringResource(judge.listener.title) else listenerAndPreset(judge)
    return listOfNotNull(
        "$name.",
        recordingInWords(recording, keep.takeIf { history?.nights?.isEmpty() == true }),
        if (microphone.isBlank() || microphone == AudioInputDevice.PHONE_MIC.name) null else stringResource(R.string.title_with_limit, stringResource(R.string.section_microphone), microphone) + "."
    ).joinToString(" ").withWholeNumbers()
}

/** The AI was chosen but is not here, for example because the settings come from another phone. */
@Composable
private fun ModelMissing(ear: EarController) {
    val state by ear.state.collectAsState()
    var isGetting by rememberSaveable { mutableStateOf(false) }
    SettingCard("model_missing_card") {
        SettingText(stringResource(if (state == EarState.Unsupported) R.string.model_unsupported else R.string.model_gone))
        if (state != EarState.Unsupported) TextButton(onClick = { isGetting = true }, modifier = Modifier.testTag("get_missing_model_button")) { Text(stringResource(R.string.get_model)) }
    }
    if (isGetting) GetModelDialog(ear, onReady = { isGetting = false }, onDismiss = { isGetting = false })
}

/** What most people open the app for in the morning. Says the same as the newest night in History, because it is the same. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LastNight(viewModel: SnoreViewModel, onOpenHistory: () -> Unit, onDoctor: () -> Unit) {
    // Takes a moment after a year of nights
    val history = viewModel.history.collectAsState().value ?: return
    val night = history.nights.firstOrNull { it.summary != null }
    val trace = night?.let { loadTrace(viewModel, it.sessions) }
    // All of the night at once, so that nothing moves under a finger
    if (night != null && trace == null && night.tracedSessions.isNotEmpty()) return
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
        // Whoever got no sound from the microphone can't know whether there was snoring
        if (night.events.isNotEmpty()) SettingText(snoringInWords(currentResources(), night, history.intensities), Modifier.testTag("night_episodes"))
        else if (night.isWithoutSnoring) {
            NoSnoring(night, trace, viewModel)
            HealthNote(onDoctor)
        }
        LongGaps(night)
        if (trace != null) RoomText(trace.room)
        // The usual case needs no words here. History always says it
        if (night.parts.any { it.lacksNetwork }) NightOrigin(night, viewModel.ear, isOpen = true)
        NightDetails(viewModel, history, night, trace, onAnalyse = night.tracedSessions.ifEmpty { null }?.let { ids ->
            { focus ->
                viewModel.openAnalysis(ids, focus)
                onOpenHistory()
            }
        })
    }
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
    // Follows the choice between 12 and 24 hours in Android
    val time = android.text.format.DateFormat.getTimeFormat(context)
    return listOf(start, end).map { time.format(Date(it)) }.distinct().joinToString(" – ").withBreak(context, breakMinutes)
}

/** @param minutes for how long monitoring was switched off in between */
private fun String.withBreak(context: Context, minutes: Double) = if (minutes < 1) this else context.getString(R.string.switched_off_for, this, formatDuration(minutes * 60))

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
private fun NoSnoring(night: HistoryNight, trace: NightTrace?, viewModel: SnoreViewModel) {
    val recording by viewModel.recording.collectAsState()
    val texts = ArrayList<Int>()
    texts += R.string.no_snoring_detected
    if (trace != null) {
        texts += if (trace.points.isNotEmpty()) R.string.no_snoring_analysis else R.string.no_sounds
        if (recording != RecordingMode.NIGHTS && night.sound?.isWholeNight != true) texts += R.string.no_snoring_record
    }
    SettingText(texts.map { stringResource(it) }.joinToString(" "), Modifier.testTag("no_snoring_text"))
}
