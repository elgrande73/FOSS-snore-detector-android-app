package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import com.aistudio.snoredetector.afkwd.viewmodel.EarController

@get:StringRes
val Listener.title: Int
    get() = when (this) {
        Listener.CLASSIC -> R.string.classic
        Listener.TOGETHER -> R.string.together
        Listener.TRAINED_EAR -> R.string.trained_ear
    }

@get:StringRes
private val Listener.text: Int
    get() = when (this) {
        Listener.CLASSIC -> R.string.classic_text
        Listener.TOGETHER -> R.string.together_text
        Listener.TRAINED_EAR -> R.string.trained_ear_text
    }

/** That it listens at this moment. */
@get:StringRes
val Listener.listens: Int
    get() = when (this) {
        Listener.CLASSIC -> R.string.classic_listens
        Listener.TOGETHER -> R.string.both_listen
        Listener.TRAINED_EAR -> R.string.ai_listens
    }

/**
 * Who judges the likeness and the repetition of a sound, and the AI model that it needs. The AI alone is below "Fine-tuning"
 * and only here if it is the one in use. See "Who listens" in CONCEPT.md.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListenerCard(ear: EarController, config: DetectionConfig, onChange: (DetectionConfig) -> Unit) {
    val state by ear.state.collectAsState()
    // Who was tapped while the model was missing
    var wanted by rememberSaveable { mutableStateOf(config.listener) }
    var isGetting by rememberSaveable { mutableStateOf(false) }
    var isAbout by rememberSaveable { mutableStateOf(false) }
    val isReady = state is EarState.Ready

    fun getModel(listener: Listener) {
        wanted = listener
        isGetting = true
    }

    SettingCard("listener_card") {
        SettingTitle(stringResource(R.string.detection))
        Column(Modifier.selectableGroup()) {
            for (listener in Listener.entries) if (listener != Listener.TRAINED_EAR || listener == config.listener) ListenerChoice(listener, isChosen = listener == config.listener, isEnabled = !listener.usesNetwork || state != EarState.Unsupported) {
                if (listener.usesNetwork && !isReady) getModel(listener) else onChange(config.copy(listener = listener))
            }
        }
        HorizontalDivider()
        if (state == EarState.Unsupported) SettingText(stringResource(R.string.model_unsupported))
        else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SettingText(
                if (isReady) stringResource(R.string.model_is_here) else stringResource(R.string.model_is_missing, SessionRecordingStore.formatSize(EarModel.BYTES)).withWholeNumbers(),
                Modifier.align(Alignment.CenterVertically).testTag("model_text")
            )
            if (isReady) TextButton(onClick = { isAbout = true }, modifier = Modifier.testTag("about_model_button")) { Text(stringResource(R.string.about_model)) }
            // Whoever gets it here has not said yet who shall listen
            else TextButton(onClick = { getModel(config.listener) }, modifier = Modifier.testTag("get_model_button")) { Text(stringResource(R.string.get_model)) }
        }
        NightsSoFar(ear)
    }

    val progress by OldNightsJob.progress.collectAsState()
    // Again when a night is done
    LaunchedEffect(progress?.nights) { ear.lookForOldNights() }
    if (isGetting) GetModelDialog(ear, onReady = {
        isGetting = false
        if (wanted != config.listener) onChange(config.copy(listener = wanted))
    }, onDismiss = { isGetting = false })
    if (isAbout) AboutModelDialog(ear) { isAbout = false }
}

/** Next to what the app advises. */
@Composable
private fun Recommended(modifier: Modifier = Modifier) = Text(
    stringResource(R.string.recommended), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier = modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 8.dp, vertical = 2.dp)
)

/** Lets the AI decide alone. Few people need that, so it is below "Fine-tuning". */
@Composable
fun AiAloneCard(ear: EarController, config: DetectionConfig, onChange: (DetectionConfig) -> Unit) {
    val state by ear.state.collectAsState()
    val isAlone = config.listener == Listener.TRAINED_EAR
    if (state != EarState.Unsupported || isAlone) SettingCard("ai_alone_card") {
        SwitchRow(
            title = stringResource(R.string.ai_alone),
            text = listOfNotNull(stringResource(R.string.trained_ear_text), if (state is EarState.Ready) null else stringResource(R.string.ai_alone_needs)).joinToString(" "),
            checked = isAlone,
            onCheckedChange = { onChange(config.copy(listener = if (it) Listener.TRAINED_EAR else Listener.TOGETHER)) },
            testTag = "ai_alone_switch",
            enabled = state is EarState.Ready || isAlone
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListenerChoice(listener: Listener, isChosen: Boolean, isEnabled: Boolean, onChoose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(isChosen, enabled = isEnabled, role = Role.RadioButton, onClick = onChoose)
            .padding(vertical = 8.dp)
            .testTag("listener_${listener.name.lowercase()}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = isChosen, onClick = null, enabled = isEnabled)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SettingTitle(stringResource(listener.title))
                if (listener == Listener.TOGETHER && isEnabled) Recommended(Modifier.align(Alignment.CenterVertically))
            }
            SettingText(stringResource(listener.text))
        }
    }
}
