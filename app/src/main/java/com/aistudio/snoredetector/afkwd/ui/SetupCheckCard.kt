package com.aistudio.snoredetector.afkwd.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_check_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Test your setup",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            when (state) {
                is SetupCheckState.Running -> RunningContent(state, onStop)
                is SetupCheckState.Finished -> {
                    ReportContent(state.report)
                    state.report.suggestion?.let { Suggestion(it, config, onUse = { onUseSuggestion(it) }) }
                }
                is SetupCheckState.Failed -> Hint(problemText(state.problem), isError = true)
                SetupCheckState.Idle -> Hint(
                    "Listens for ${SetupCheckController.DURATION_SECONDS} seconds with the selected microphone. First " +
                        "stay quiet, then snore from where you sleep. Nothing is saved."
                )
            }

            if (state !is SetupCheckState.Running) {
                if (isMonitoring) {
                    Hint("Stop monitoring on the Dashboard to run the check.")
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
                        when {
                            needsPermission -> "Grant Microphone Access"
                            state == SetupCheckState.Idle -> "Run Setup Check"
                            else -> "Run Again"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RunningContent(state: SetupCheckState.Running, onStop: () -> Unit) {
    val quiet = state.elapsedSeconds < SetupCheckController.QUIET_SECONDS
    Text(
        text = if (quiet) {
            "Stay quiet: measuring the room"
        } else {
            "Now snore six times, about every three seconds, and breathe out quietly in between"
        },
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.testTag("setup_check_prompt")
    )
    LinearProgressIndicator(
        progress = { state.elapsedSeconds.toFloat() / SetupCheckController.DURATION_SECONDS },
        modifier = Modifier.fillMaxWidth()
    )
    Hint(
        "${SetupCheckController.DURATION_SECONDS - state.elapsedSeconds} s left" +
            if (quiet) "" else ", sounds heard: ${state.soundsHeard}",
        modifier = Modifier.testTag("setup_check_progress")
    )
    OutlinedButton(
        onClick = onStop,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_check_cancel")
    ) {
        Text("Cancel")
    }
}

@Composable
private fun ReportContent(report: SetupCheckReport) {
    if (report.verdict != SetupVerdict.NO_SIGNAL) {
        Text(
            text = "Your room: about ${report.roomDb.roundToInt()} dB, ${roomText(report.roomDb)}",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("setup_check_room")
        )
    }
    Hint(
        verdictText(report),
        isError = report.verdict != SetupVerdict.DETECTED,
        modifier = Modifier.testTag("setup_check_verdict")
    )
    if (report.pausedForMedia) {
        Hint(
            "Media was playing, which pauses detection just as it does during monitoring. " +
                "Stop playback and run the check again, or play the test sound from another device.",
            isError = true
        )
    }
    report.criteria.forEach { it.Row() }
}

@Composable
private fun Suggestion(suggested: DetectionConfig, current: DetectionConfig, onUse: () -> Unit) {
    val changed = Criterion.entries.filter { suggested.threshold(it) != current.threshold(it) }
    if (Criterion.entries.all { current.threshold(it) <= suggested.threshold(it) }) {
        Hint("The settings now fit your test sounds.", modifier = Modifier.testTag("setup_check_suggestion_applied"))
        return
    }
    Hint(
        "Only one thing was missing. These settings would count your test sounds, but also more sounds that " +
            "aren't snores: " + changed.joinToString { "${it.title}, at least ${it.format(suggested.threshold(it))}" } + "."
    )
    OutlinedButton(
        onClick = onUse,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_check_use_suggestion")
    ) {
        Text("Use these settings")
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier, isError: Boolean = false) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

/** What a level means in a bedroom at night. */
private fun roomText(db: Float): String = when {
    db < 36 -> "quiet"
    db < 46 -> "some background noise"
    else -> "loud background noise, faint snores will be missed"
}

private fun verdictText(report: SetupCheckReport): String = when (report.verdict) {
    SetupVerdict.DETECTED -> "Your test sounds count as snores."
    SetupVerdict.NOT_DETECTED ->
        "Your test sounds don't count as snores" + (report.rejection?.let { ": ${it.text.replaceFirstChar(Char::lowercase)}." } ?: ".")
    SetupVerdict.NO_TEST_SOUND ->
        "Nothing stood out from the room. Try again louder or closer to the microphone."
    SetupVerdict.NO_SIGNAL ->
        "The microphone only delivered silence. Check the selected microphone in Settings and that microphone " +
            "access isn't turned off in the system privacy settings."
}

private fun problemText(problem: SetupCheckProblem): String = when (problem) {
    SetupCheckProblem.PERMISSION_MISSING -> "The setup check needs microphone access."
    SetupCheckProblem.MONITORING_ACTIVE -> "The setup check can't run while monitoring is active."
    SetupCheckProblem.MIC_UNAVAILABLE -> "The microphone isn't available. It may be in use by another app."
}
