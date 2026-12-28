package com.aistudio.snoredetector.afkwd.ui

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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.CriterionResult
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.rejection
import java.util.Locale

/** The last sound the microphone picked up and how it did, so that nobody has to guess what a setting does. */
@Composable
fun LastSoundCard(sound: Sound?, config: DetectionConfig) {
    if (sound == null) {
        SettingCard("last_sound_card") {
            SettingTitle("Last sound")
            SettingText("Nothing has stood out from the room yet.")
        }
        return
    }
    SoundCard(
        title = "Last sound",
        sound = TracePoint.of(sound, config),
        config = config,
        verdict = when (val rejection = sound.rejection(config)) {
            null -> "Counts as a snore."
            Rejection.NOT_REPEATED -> "Could be a snore. It counts once similar sounds follow."
            else -> "Not a snore: ${rejection.text.replaceFirstChar { it.lowercase() }}."
        },
        testTag = "last_sound_card"
    )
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
        SettingTitle(String.format(Locale.getDefault(), "%s: %.1f s", title, sound.seconds))
        CriterionResult(Criterion.LOUDNESS, sound.loudness, config.minLoudness).Row()
        CriterionResult(Criterion.LIKENESS, sound.likeness, config.minLikeness).Row()
        CriterionResult(Criterion.REPEATS, sound.repeats.toFloat(), config.minRepeats.toFloat()).Row()
        Text(verdict, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        actions()
    }
}

/** A criterion with the measured and the required value. */
@Composable
fun CriterionResult.Row(modifier: Modifier = Modifier) {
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
                text = "${criterion.title}: ${criterion.format(measured)}",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Needs at least ${criterion.format(threshold)}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = if (isMet) Icons.Default.Check else Icons.Default.Close,
            contentDescription = if (isMet) "Met" else "Not met",
            tint = if (isMet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
