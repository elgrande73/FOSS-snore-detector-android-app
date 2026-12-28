package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.BREATH_SECONDS
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.CriterionResult
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.missing

/**
 * The last sound the microphone picked up and how it did, so that nobody has to guess what a setting does.
 * @param isSeriesOver whether it is too late for another sound to go on with its series.
 */
@Composable
fun LastSoundCard(sound: Sound?, isSeriesOver: Boolean, config: DetectionConfig) {
    val title = stringResource(R.string.last_sound)
    if (sound == null) {
        SettingCard("last_sound_card") {
            SettingTitle(title)
            SettingText(stringResource(R.string.no_sound_yet))
        }
        return
    }
    SoundCard(
        title = stringResource(R.string.sound_title, title, sound.seconds),
        sound = TracePoint.of(sound, config),
        config = config,
        // From the same values as the ticks, so that both always say the same
        verdict = verdict(currentResources(), sound.isSnore, sound.missing(config), config.minSeries - sound.series, isSeriesOver),
        testTag = "last_sound_card"
    )
}

private fun verdict(resources: Resources, isSnore: Boolean, missing: Rejection?, moreNeeded: Int, isSeriesOver: Boolean): String = when {
    missing == null -> resources.getString(R.string.counted_as_snore)
    isSnore -> resources.getString(R.string.counted_in_episode)
    missing != Rejection.NOT_REPEATED -> resources.getString(R.string.not_a_snore_because, resources.getString(missing.text).afterColon())
    isSeriesOver -> resources.getString(R.string.could_have_been_snore, BREATH_SECONDS)
    else -> resources.getQuantityString(R.plurals.could_be_snore, moreNeeded, moreNeeded, BREATH_SECONDS)
}

/** One sound with its values for the three criteria. */
@Composable
fun SoundCard(
    title: String,
    sound: TracePoint,
    config: DetectionConfig,
    verdict: String,
    testTag: String
) {
    SettingCard(testTag) {
        SettingTitle(title)
        CriterionResult(Criterion.LOUDNESS, sound.loudness, config.minLoudness).Row()
        CriterionResult(Criterion.LIKENESS, sound.likeness, config.minLikeness).Row()
        CriterionResult(Criterion.REPETITION, sound.series.toFloat(), config.minSeries.toFloat()).Row()
        Text(verdict, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** A criterion with the measured and the required value. */
@Composable
fun CriterionResult.Row(modifier: Modifier = Modifier) {
    val resources = currentResources()
    val limit = criterion.formatLimit(resources, threshold)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("criterion_result_${criterion.name.lowercase()}")
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.title_with_limit, stringResource(criterion.title), criterion.format(resources, measured)),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (criterion == Criterion.REPETITION && threshold <= 1f) limit else stringResource(R.string.needs, limit.afterColon()),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = if (isMet) Icons.Default.Check else Icons.Default.Close,
            contentDescription = stringResource(if (isMet) R.string.met else R.string.not_met),
            tint = if (isMet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
