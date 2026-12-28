package com.aistudio.snoredetector.afkwd.ui

import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import kotlin.math.roundToInt

// The wording of the detection criteria, so that every screen uses the same names and units.

val Criterion.title: String
    get() = when (this) {
        Criterion.LOUDNESS -> "Loudness"
        Criterion.LIKENESS -> "Snore likeness"
        Criterion.REPEATS -> "Repetition"
    }

/** [value] with its unit, for example "12 dB above the room". */
fun Criterion.format(value: Float): String {
    val number = value.roundToInt()
    return when (this) {
        Criterion.LOUDNESS -> "$number dB above the room"
        Criterion.LIKENESS -> "$number%"
        Criterion.REPEATS -> if (number == 1) "1 similar sound" else "$number similar sounds"
    }
}

fun DetectionConfig.threshold(criterion: Criterion): Float = when (criterion) {
    Criterion.LOUDNESS -> minLoudness
    Criterion.LIKENESS -> minLikeness
    Criterion.REPEATS -> minRepeats.toFloat()
}

fun DetectionConfig.withThreshold(criterion: Criterion, value: Float): DetectionConfig = when (criterion) {
    Criterion.LOUDNESS -> copy(minLoudness = value.roundToInt().toFloat())
    Criterion.LIKENESS -> copy(minLikeness = (value / 5).roundToInt() * 5f)
    Criterion.REPEATS -> copy(minRepeats = value.roundToInt())
}

/** Why a sound did not count, in words that name what it was like. */
val Rejection.text: String
    get() = when (this) {
        Rejection.TOO_QUIET -> "Too quiet compared with the room"
        Rejection.UNSTEADY -> "Changes too much, like speech or movement"
        Rejection.VOICE -> "Has a clear pitch, like a voice or a hum"
        Rejection.LENGTH -> "Too long or too short for a breath"
        Rejection.BREATHING -> "Quiet and not deep, like breathing"
        Rejection.NOT_REPEATED -> "Nothing similar often enough around it"
    }
