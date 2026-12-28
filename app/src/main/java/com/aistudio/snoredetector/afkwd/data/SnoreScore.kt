package com.aistudio.snoredetector.afkwd.data

import kotlin.math.roundToInt

/** A score and the two values behind it, so that the app can show how it comes about. */
data class ScoreBreakdown(
    val score: Int,
    /** Part of the monitored time spent snoring, in percent. */
    val snoringPercent: Double,
    /** How far the snoring rose above the room on average, in dB. Null if that wasn't measured. */
    val loudness: Double?,
    /** How much the points count because of the loudness. */
    val loudnessFactor: Double
) {
    /** Points for the time alone. */
    val timePoints: Double get() = snoringPercent * SnoreScore.POINTS_PER_PERCENT
}

/**
 * The nightly snore score: 0 (no snoring recorded) to 100, lower is better.
 *
 *     score = 2 × percent of the night spent snoring × loudness factor, 100 at the most
 *
 * The factor is 0.5 for snoring up to 8 dB above the room, 1 at 16 dB and 1.5 from 24 dB on. Real
 * nights average 10 to 20 dB. Loudness is measured against the room, because phones differ in how
 * loud they record. The Stats tab explains this to the user; keep the two in step. The score
 * describes recorded sound only and is not a medical measure.
 */
object SnoreScore {
    const val POINTS_PER_PERCENT = 2.0
    const val FAINT_DB = 8.0
    const val LOUD_DB = 24.0
    const val FAINT_FACTOR = 0.5
    const val LOUD_FACTOR = 1.5

    /** Returns null when nothing was monitored: there is no share of zero time. */
    fun calculate(monitoredMinutes: Double, snoreMinutes: Double, loudness: Double?): ScoreBreakdown? {
        if (monitoredMinutes <= 0.0) return null
        val percent = (100 * snoreMinutes / monitoredMinutes).coerceIn(0.0, 100.0)
        val factor = if (loudness == null) 1.0 else {
            val position = ((loudness - FAINT_DB) / (LOUD_DB - FAINT_DB)).coerceIn(0.0, 1.0)
            FAINT_FACTOR + position * (LOUD_FACTOR - FAINT_FACTOR)
        }
        return ScoreBreakdown(
            score = (percent * POINTS_PER_PERCENT * factor).coerceAtMost(100.0).roundToInt(),
            snoringPercent = percent,
            loudness = loudness,
            loudnessFactor = factor
        )
    }
}
