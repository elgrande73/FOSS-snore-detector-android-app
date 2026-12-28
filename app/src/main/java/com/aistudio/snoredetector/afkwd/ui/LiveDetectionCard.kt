package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.CriterionResult
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LiveReading
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SnoreDetector
import com.aistudio.snoredetector.afkwd.dsp.missing

/**
 * How the sound that is going on, or else the last one, does on the three criteria. When all bars
 * are full it counts as a snore at that moment.
 */
@Composable
fun DetectionCard(reading: LiveReading?, config: DetectionConfig) {
    val sound = reading?.let { it.currentSound ?: it.lastSound }
    val isGoingOn = reading?.currentSound != null
    val secondsLeft = if (sound == null) 0 else secondsLeft(sound.startMillis, reading.timeMillis)

    SettingCard("detection_card", isHighlighted = sound?.meets(config) == true && secondsLeft > 0) {
        SettingTitle(stringResource(if (isGoingOn) R.string.this_sound else R.string.last_sound))
        CriterionResult(Criterion.LOUDNESS, sound?.loudness ?: 0f, config.minLoudness).Bar()
        CriterionResult(Criterion.LIKENESS, sound?.likeness ?: 0f, config.minLikeness).Bar()
        CriterionResult(Criterion.REPETITION, sound?.series?.toFloat() ?: 0f, config.minSeries.toFloat()).Bar()
        Text(
            text = when {
                sound == null -> stringResource(R.string.waiting_for_sound)
                isGoingOn -> stringResource(R.string.listening_to_sound)
                // From the same values as the bars, so that both always say the same
                else -> verdict(currentResources(), sound.missing(config), config.minSeries - sound.series, secondsLeft)
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("detection_verdict")
        )
    }
}

/** How long the next sound of the series can take. */
internal fun secondsLeft(startMillis: Long, nowMillis: Long): Int =
    ((startMillis + SnoreDetector.NEXT_SECONDS * 1000L - nowMillis + 999) / 1000).toInt().coerceIn(0, SnoreDetector.NEXT_SECONDS)

private fun verdict(resources: Resources, missing: Rejection?, moreNeeded: Int, secondsLeft: Int): String = when {
    missing == null -> resources.getString(R.string.counted_as_snore)
    missing != Rejection.NOT_REPEATED -> resources.getString(R.string.not_a_snore_because, resources.getString(missing.text).afterColon())
    secondsLeft > 0 -> resources.getQuantityString(R.plurals.could_be_snore, moreNeeded, moreNeeded, secondsLeft)
    else -> resources.getString(R.string.could_have_been_snore, SnoreDetector.NEXT_SECONDS)
}

/** One sound with its values for the three criteria. */
@Composable
fun SoundCard(
    title: String,
    sound: TracePoint,
    config: DetectionConfig,
    verdict: String,
    testTag: String,
    actions: @Composable () -> Unit = {}
) {
    SettingCard(testTag) {
        SettingTitle(title)
        CriterionResult(Criterion.LOUDNESS, sound.loudness, config.minLoudness).Bar()
        CriterionResult(Criterion.LIKENESS, sound.likeness, config.minLikeness).Bar()
        CriterionResult(Criterion.REPETITION, sound.series.toFloat(), config.minSeries.toFloat()).Bar()
        Text(verdict, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        actions()
    }
}

/** A criterion with a bar that is full when the limit is reached. A series fills it sound by sound. */
@Composable
fun CriterionResult.Bar(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val state = stringResource(if (isMet) R.string.met else R.string.not_met)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("criterion_result_${criterion.name.lowercase()}")
            .semantics(mergeDescendants = true) { stateDescription = state },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(modifier = Modifier.weight(1f)) { LabelValueRow(stringResource(criterion.title), valueText(currentResources())) }
            // Keeps its place, so that nothing moves when a limit is reached
            Box(Modifier.size(18.dp)) {
                if (isMet) Icon(Icons.Default.Check, contentDescription = null, tint = colors.primary)
            }
        }
        val color = if (isMet) colors.primary else colors.outline
        if (criterion == Criterion.REPETITION) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (place in 1..threshold.toInt().coerceAtLeast(1)) Gauge(if (measured >= place) 1f else 0f, color, Modifier.weight(1f))
            }
        } else {
            Gauge(fulfillment, color)
        }
    }
}

@Composable
private fun Gauge(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(fraction, label = "criterion")
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(
            Modifier
                .fillMaxWidth(shown)
                .fillMaxHeight()
                .background(color)
        )
    }
}

/** For example "18 dB above the room (needs 7)" or "2 of 3 in a row". */
private fun CriterionResult.valueText(resources: Resources): String {
    val value = criterion.format(resources, measured)
    val needed = threshold.toInt()
    fun withLimit(limit: String) = resources.getString(R.string.value_needs, value, limit)
    return when (criterion) {
        Criterion.LOUDNESS -> withLimit("$needed")
        Criterion.LIKENESS -> withLimit(criterion.format(resources, threshold))
        Criterion.REPETITION -> if (measured > threshold) withLimit("$needed") else resources.getString(R.string.some_in_a_row, measured.toInt(), needed)
    }
}
