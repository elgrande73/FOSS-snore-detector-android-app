package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Somebody who drags a slider has not decided yet. */
private const val PAUSE_MILLIS = 100L

/**
 * How much snoring each of the three finds in this night with the other settings as they are, and the way to choose one of
 * them. That is how people find out who fits them.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ListenerFindings(night: HistoryNight, trace: NightTrace, config: DetectionConfig, onChange: (DetectionConfig) -> Unit) {
    // Not here, because the sliders would have to wait
    val found by produceState<Map<Listener, Double>?>(null, night.key, config.copy(listener = Listener.CLASSIC)) {
        if (value != null) delay(PAUSE_MILLIS)
        value = withContext(Dispatchers.Default) {
            Listener.entries.associateWith { listener ->
                ensureActive()
                night.with(trace.with(config.copy(listener = listener))).snoringSeconds
            }
        }
    }
    fun time(listener: Listener) = found?.get(listener)?.let(::formatDuration) ?: "–"
    val size = cappedSp(13f, maxScale = 1.3f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.each_listener_finds),
            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface
        )
        // Three of them only fit next to each other if there is enough room
        if (isNarrowForText()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (listener in Listener.entries) FilterChip(
                selected = listener == config.listener,
                onClick = { onChange(config.copy(listener = listener)) },
                label = { Text(stringResource(R.string.title_with_limit, stringResource(listener.title), time(listener))) },
                modifier = Modifier.testTag("finds_${listener.name.lowercase()}")
            )
        } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            for ((index, listener) in Listener.entries.withIndex()) SegmentedButton(
                selected = listener == config.listener,
                onClick = { onChange(config.copy(listener = listener)) },
                shape = SegmentedButtonDefaults.itemShape(index, Listener.entries.size),
                icon = {},
                modifier = Modifier.testTag("finds_${listener.name.lowercase()}")
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(listener.title), fontSize = size, lineHeight = size * 1.3f, textAlign = TextAlign.Center)
                    Text(time(listener), fontSize = size, lineHeight = size * 1.3f, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (!trace.isHeardByNetwork) SettingText(stringResource(R.string.night_partly_heard), Modifier.testTag("night_partly_heard"))
    }
}

/** What the AI and Classic say about a sound, for example "Snore likeness 80%: AI 96%, Classic 50%". Null if the AI has not heard it. */
fun opinions(resources: Resources, sound: TracePoint): String? {
    val hearing = sound.hearing ?: return null
    fun line(criterion: Criterion, together: Number, network: Int, classic: Int): String {
        val (all, first, second) = listOf(together, network, classic).map { criterion.formatMeasured(resources, it.toFloat()) }
        return resources.getString(R.string.two_opinions, resources.getString(criterion.title), all, first, second)
    }
    return line(Criterion.LIKENESS, sound.likeness, hearing.likeness, sound.classic.likeness) + "\n" +
        line(Criterion.REPETITION, sound.series, sound.inARow, sound.classic.series)
}
