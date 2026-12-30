package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The frequency bands the app listens to: 60 Hz to 6.6 kHz, about as finely divided as the ear does.
 *
 * Rumble below 60 Hz is left out. It makes up most of the energy in a quiet bedroom although nobody
 * hears it, and used to make a quiet room read 50 to 60 dB.
 */
object Bands {
    private val EDGES_HZ = intArrayOf(
        60, 100, 150, 200, 270, 350, 450, 570, 710, 880, 1080, 1320, 1610, 1960, 2380, 2900, 3500, 4300, 5300, 6600
    )
    val COUNT = EDGES_HZ.size - 1

    /** Properties of a sound's tone start here: the 60 to 100 Hz band is still mostly rumble. */
    const val FIRST_TONE_BAND = 1

    /** Bands up to 880 Hz count as deep. */
    const val LAST_DEEP_BAND = 8

    /** First spectrum step of every band, and the end of the last one. */
    val STEPS = IntArray(EDGES_HZ.size) { (EDGES_HZ[it] / SpectrumAnalyzer.HZ_PER_STEP).roundToInt() }

    val WIDTH_HZ = FloatArray(COUNT) { (STEPS[it + 1] - STEPS[it]) * SpectrumAnalyzer.HZ_PER_STEP }

    /** How strongly the ear hears each band: the A-weighting of sound level meters, as a power factor. */
    val HEARING = FloatArray(COUNT) { band ->
        (STEPS[band] until STEPS[band + 1]).map { hearing(it * SpectrumAnalyzer.HZ_PER_STEP.toDouble()) }.average().toFloat()
    }

    /** The quietest background that is assumed, 25 dB(A) or -87 dB full scale. Some microphones deliver pure silence. */
    val QUIETEST = FloatArray(COUNT).also { floor ->
        for (band in 0 until COUNT) floor[band] = 1f / sqrt(sqrt(EDGES_HZ[band].toFloat() * EDGES_HZ[band + 1]))
        val scale = 10.0.pow(-8.7).toFloat() / loudness(floor, 0)
        for (band in 0 until COUNT) floor[band] *= scale
    }

    private fun hearing(hz: Double): Double {
        val f = hz * hz
        val gain = 12194.0 * 12194.0 * f * f /
            ((f + 20.6 * 20.6) * sqrt((f + 107.7 * 107.7) * (f + 737.9 * 737.9)) * (f + 12194.0 * 12194.0))
        return gain * gain * 10.0.pow(0.2)
    }

    /** The power of the bands starting at [offset], weighted the way the ear hears them. */
    fun loudness(bands: FloatArray, offset: Int): Float {
        var sum = 0f
        for (band in 0 until COUNT) sum += bands[offset + band] * HEARING[band]
        return sum
    }

    /**
     * How differently two sounds are colored, from 0 (the same) to 100 percent. Only the
     * distribution over the bands counts, not how loud the sounds are.
     */
    fun toneDifference(a: FloatArray, aOffset: Int, b: FloatArray, bOffset: Int): Float {
        var both = 0f
        var powerA = 0f
        var powerB = 0f
        for (band in FIRST_TONE_BAND until COUNT) {
            val x = a[aOffset + band]
            val y = b[bOffset + band]
            both += sqrt(x * y)
            powerA += x
            powerB += y
        }
        if (powerA <= 0f || powerB <= 0f) return 100f
        return (1f - both / sqrt(powerA * powerB)).coerceIn(0f, 1f) * 100f
    }
}

/** [power] relative to full scale, in decibels. */
internal fun decibels(power: Float): Float = 10f * log10(power.coerceAtLeast(1e-14f))
