package com.aistudio.snoredetector.afkwd.ui

import android.Manifest
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.RoomNoise
import com.aistudio.snoredetector.afkwd.audio.SetupCheckController
import com.aistudio.snoredetector.afkwd.audio.SetupCheckProblem
import com.aistudio.snoredetector.afkwd.audio.SetupCheckState
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SetupCheckReport
import com.aistudio.snoredetector.afkwd.dsp.SetupVerdict
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import kotlin.math.roundToInt

/**
 * Stops the check when the app leaves the foreground or this composable leaves the screen.
 *
 * Call it from the tab, not from inside the LazyColumn item: scrolling the card out of view
 * disposes the item, and that mustn't end the check.
 */
@Composable
fun StopSetupCheckWhenLeaving(onLeave: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) onLeave()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onLeave()
        }
    }
}

@Composable
fun SetupCheckCard(viewModel: SnoreViewModel) {
    val state by viewModel.setupCheck.state.collectAsState()
    val isMonitoring by SnoreDetectionService.isServiceRunning.collectAsState()
    val config by viewModel.detection.collectAsState()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startSetupCheck()
    }

    SetupCheckCardContent(
        state = state,
        isMonitoring = isMonitoring,
        config = config,
        onStart = viewModel::startSetupCheck,
        onStop = viewModel.setupCheck::stop,
        onRequestPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        onUseSuggestion = viewModel::updateDetection
    )
}

@Composable
fun SetupCheckCardContent(
    state: SetupCheckState,
    isMonitoring: Boolean,
    config: DetectionConfig,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRequestPermission: () -> Unit,
    onUseSuggestion: (DetectionConfig) -> Unit = {}
) {
    SettingCard("setup_check_card") {
        SettingTitle(stringResource(R.string.test_title))

        when (state) {
            is SetupCheckState.Running -> RunningContent(state, onStop)
            is SetupCheckState.Finished -> {
                ReportContent(state.report)
                state.report.suggestion?.let { Suggestion(it, config, onUse = { onUseSuggestion(it) }) }
            }
            is SetupCheckState.Failed -> Hint(stringResource(problemText(state.problem)), isError = true)
            SetupCheckState.Idle -> Hint(stringResource(R.string.test_intro, SetupCheckController.DURATION_SECONDS))
        }

        if (state !is SetupCheckState.Running) {
            if (isMonitoring) {
                Hint(stringResource(R.string.test_stop_first))
            }
            val needsPermission = state == SetupCheckState.Failed(SetupCheckProblem.PERMISSION_MISSING)
            Button(
                onClick = if (needsPermission) onRequestPermission else onStart,
                enabled = !isMonitoring,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("setup_check_start")
            ) {
                Text(
                    stringResource(
                        when {
                            needsPermission -> R.string.permission_title
                            state == SetupCheckState.Idle -> R.string.test_start
                            else -> R.string.test_again
                        }
                    )
                )
            }
        }
    }
}

@Composable
private fun RunningContent(state: SetupCheckState.Running, onStop: () -> Unit) {
    val quiet = state.elapsedSeconds < SetupCheckController.QUIET_SECONDS
    Text(
        text = stringResource(if (quiet) R.string.test_quiet else R.string.test_snore),
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.testTag("setup_check_prompt")
    )
    LinearProgressIndicator(
        progress = { state.elapsedSeconds.toFloat() / SetupCheckController.DURATION_SECONDS },
        modifier = Modifier.fillMaxWidth()
    )
    val secondsLeft = SetupCheckController.DURATION_SECONDS - state.elapsedSeconds
    Hint(
        if (quiet) stringResource(R.string.test_seconds_left, secondsLeft)
        else stringResource(R.string.test_seconds_left_heard, secondsLeft, state.soundsHeard),
        modifier = Modifier.testTag("setup_check_progress")
    )
    OutlinedButton(
        onClick = onStop,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_check_cancel")
    ) {
        Text(stringResource(R.string.cancel))
    }
}

@Composable
private fun ReportContent(report: SetupCheckReport) {
    if (report.verdict != SetupVerdict.NO_SIGNAL) {
        Text(
            text = stringResource(roomText(report.roomDb), report.roomDb.roundToInt()),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("setup_check_room")
        )
    }
    Hint(
        verdictText(currentResources(), report),
        isError = report.verdict != SetupVerdict.DETECTED,
        modifier = Modifier.testTag("setup_check_verdict")
    )
    report.criteria.forEach { it.Row() }
}

@Composable
private fun Suggestion(suggested: DetectionConfig, current: DetectionConfig, onUse: () -> Unit) {
    val changed = Criterion.entries.filter { suggested.threshold(it) != current.threshold(it) }
    if (Criterion.entries.all { current.threshold(it) <= suggested.threshold(it) }) {
        Hint(stringResource(R.string.test_fits), modifier = Modifier.testTag("setup_check_suggestion_applied"))
        return
    }
    val resources = currentResources()
    Hint(stringResource(R.string.test_suggestion, changed.joinToString { it.titleWithLimit(resources, suggested.threshold(it)) }))
    OutlinedButton(
        onClick = onUse,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_check_use_suggestion")
    ) {
        Text(stringResource(R.string.use_these_settings))
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier, isError: Boolean = false) {
    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

@StringRes
private fun roomText(db: Float): Int = when (RoomNoise.of(db)) {
    RoomNoise.QUIET -> R.string.test_room_quiet
    RoomNoise.SOME -> R.string.test_room_some_noise
    RoomNoise.LOUD -> R.string.test_room_loud
}

private fun verdictText(resources: Resources, report: SetupCheckReport): String = when (report.verdict) {
    SetupVerdict.DETECTED -> resources.getString(R.string.test_detected)
    SetupVerdict.NOT_DETECTED -> report.rejection?.let {
        resources.getString(R.string.test_not_detected_because, resources.getString(it.text).afterColon())
    } ?: resources.getString(R.string.test_not_detected)
    SetupVerdict.NO_TEST_SOUND -> resources.getString(R.string.test_nothing_heard)
    SetupVerdict.NO_SIGNAL -> resources.getString(R.string.test_silence)
}

@StringRes
private fun problemText(problem: SetupCheckProblem): Int = when (problem) {
    SetupCheckProblem.PERMISSION_MISSING -> R.string.test_needs_microphone
    SetupCheckProblem.MONITORING_ACTIVE -> R.string.test_while_monitoring
    SetupCheckProblem.MIC_UNAVAILABLE -> R.string.test_unavailable
    SetupCheckProblem.PAUSED_FOR_MEDIA -> R.string.test_media
    SetupCheckProblem.PAUSED_FOR_CALL -> R.string.test_call
}
