package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.HeardSound
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import kotlin.math.roundToInt

// The wording of the detection criteria, so that every screen uses the same names and units.

@get:StringRes
val Criterion.title: Int
    get() = when (this) {
        Criterion.LOUDNESS -> R.string.loudness
        Criterion.LIKENESS -> R.string.likeness
        Criterion.REPETITION -> R.string.repetition
    }

/**
 * [value] with its unit, for example "12 dB above the room". Rounded down, so that a value never
 * seems to reach a limit that it missed by a little.
 */
fun Criterion.format(resources: Resources, value: Float): String = resources.getString(
    when (this) {
        Criterion.LOUDNESS -> R.string.above_room
        Criterion.LIKENESS -> R.string.percent
        Criterion.REPETITION -> R.string.in_a_row
    },
    value.toInt()
)

/** [value] for where the title of the criterion is next to it: "+12 dB". */
fun Criterion.formatMeasured(resources: Resources, value: Float): String = when (this) {
    Criterion.LOUDNESS -> "+" + resources.getString(R.string.decibels, value.toInt())
    Criterion.LIKENESS -> resources.getString(R.string.percent, value.toInt())
    Criterion.REPETITION -> value.toInt().toString()
}

/** What a criterion asks for. */
fun Criterion.formatLimit(resources: Resources, value: Float): String = when {
    this == Criterion.LOUDNESS -> resources.getString(R.string.at_least_above_room, value.toInt())
    this == Criterion.LIKENESS -> resources.getString(R.string.at_least_percent, value.toInt())
    value > 1f -> resources.getString(R.string.at_least_in_a_row, value.toInt())
    else -> resources.getString(R.string.single_sounds_count)
}

/** For example "Loudness: at least 7 dB above the room". */
fun Criterion.titleWithLimit(resources: Resources, value: Float): String =
    resources.getString(R.string.title_with_limit, resources.getString(title), formatLimit(resources, value).afterColon())

fun DetectionConfig.threshold(criterion: Criterion): Float = when (criterion) {
    Criterion.LOUDNESS -> minLoudness
    Criterion.LIKENESS -> minLikeness
    Criterion.REPETITION -> minSeries.toFloat()
}

fun DetectionConfig.withThreshold(criterion: Criterion, value: Float): DetectionConfig = when (criterion) {
    Criterion.LOUDNESS -> copy(minLoudness = value.roundToInt().toFloat())
    Criterion.LIKENESS -> copy(minLikeness = (value / 5).roundToInt() * 5f)
    Criterion.REPETITION -> copy(minSeries = value.roundToInt())
}

/** What the slider of a criterion offers. */
val Criterion.range: ClosedFloatingPointRange<Float>
    get() = when (this) {
        Criterion.LOUDNESS -> DetectionSettings.LOUDNESS_RANGE
        Criterion.LIKENESS -> DetectionSettings.LIKENESS_RANGE
        Criterion.REPETITION -> DetectionSettings.SERIES_RANGE.first.toFloat()..DetectionSettings.SERIES_RANGE.last.toFloat()
    }

val Criterion.stepSize: Float get() = if (this == Criterion.LIKENESS) 5f else 1f

/** Values between the ends of the slider. */
val Criterion.steps: Int get() = ((range.endInclusive - range.start) / stepSize).roundToInt() - 1

/** For example "Classic with AI, balanced". */
@Composable
fun listenerAndPreset(config: DetectionConfig): String =
    stringResource(config.listener.title) + ", " + stringResource(DetectionPreset.of(config)?.label ?: R.string.own_values).afterColon()

/** Why [sound] did not count, in words that name what it was like. The network can sometimes tell what it was instead of a snore. */
@StringRes
fun Rejection.textFor(sound: HeardSound): Int = when (sound.hearing?.word.takeIf { this == Rejection.UNLIKE_SNORE }) {
    null -> text
    SoundWord.TALKING -> R.string.like_talking
    SoundWord.BREATHING -> R.string.like_a_breath
    SoundWord.COUGHING -> R.string.like_coughing
    SoundWord.NOISE -> R.string.like_noise
    SoundWord.MOVEMENT -> R.string.like_movement
}

@get:StringRes
val Rejection.text: Int
    get() = when (this) {
        Rejection.TOO_QUIET -> R.string.too_quiet
        Rejection.UNSTEADY -> R.string.unsteady
        Rejection.VOICE -> R.string.voice
        Rejection.LENGTH -> R.string.wrong_length
        Rejection.BREATHING -> R.string.like_breathing
        Rejection.NOT_REPEATED -> R.string.not_repeated
        Rejection.DELETED -> R.string.episode_deleted
        Rejection.UNLIKE_SNORE -> R.string.unlike_a_snore
    }

/** How loud something was, for example "45 dB, 12 dB above the room (33 dB)". The numbers add up as they are shown. */
fun levelText(resources: Resources, roomDb: Float, aboveRoom: Float): String {
    val room = roomDb.roundToInt()
    return resources.getString(R.string.level_and_room, room + aboveRoom.toInt(), aboveRoom.toInt(), room).withWholeNumbers()
}
