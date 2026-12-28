package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.PI
import kotlin.math.cos

/**
 * Splits 64 ms of sound into [Bands] and measures how clear a voice pitch it has.
 * Reuses its buffers, so it must only be used from one thread.
 */
class SpectrumAnalyzer {
    private val real = FloatArray(WINDOW)
    private val imaginary = FloatArray(WINDOW)
    private val power = FloatArray(WINDOW / 2 + 1)

    /** Power per band of the last [analyze] call, relative to full scale. */
    val bands = FloatArray(Bands.COUNT)

    /** @param samples [WINDOW] samples between -1 and 1. */
    fun analyze(samples: FloatArray) {
        for (i in 0 until WINDOW) {
            real[i] = samples[i] * FADE[i]
            imaginary[i] = 0f
        }
        FFT.fft(real, imaginary)
        for (step in Bands.STEPS[0] until Bands.STEPS[Bands.COUNT]) {
            power[step] = (real[step] * real[step] + imaginary[step] * imaginary[step]) * POWER_SCALE
        }
        for (band in 0 until Bands.COUNT) {
            var sum = 0f
            for (step in Bands.STEPS[band] until Bands.STEPS[band + 1]) sum += power[step]
            bands[band] = sum
        }
    }

    /**
     * How clear a pitch the last analysed sound has, 0 (noise) to about 1 (a hummed note).
     *
     * Looks for the repetition of a voice between 70 and 390 Hz in the part of the sound that rises
     * above the background: [share] is that part for every band, 0 to 1.
     */
    fun pitchClarity(share: FloatArray): Float {
        var total = 0f
        var band = 0
        for (step in PITCH_FIRST_STEP..PITCH_LAST_STEP) {
            while (step >= Bands.STEPS[band + 1]) band++
            val value = power[step] * share[band]
            real[step] = value
            total += value
        }
        if (total <= 0f) return 0f

        var best = 0f
        var before = correlation(SHORTEST_PERIOD, total)
        var current = correlation(SHORTEST_PERIOD + 1, total)
        for (period in SHORTEST_PERIOD + 2..LONGEST_PERIOD) {
            val next = correlation(period, total)
            if (current >= before && current >= next && current > best) best = current
            before = current
            current = next
        }
        return best
    }

    /** How well the sound matches itself after [period] samples, corrected for the window's fade. */
    private fun correlation(period: Int, total: Float): Float {
        var sum = 0f
        for (step in PITCH_FIRST_STEP..PITCH_LAST_STEP) sum += real[step] * COSINE[step * period and WINDOW - 1]
        return sum / total / FADE_CORRELATION[period]
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val WINDOW = 1024
        const val HZ_PER_STEP = SAMPLE_RATE.toFloat() / WINDOW

        private const val PITCH_FIRST_STEP = 6      // 94 Hz
        private const val PITCH_LAST_STEP = 96      // 1500 Hz
        private const val SHORTEST_PERIOD = 40      // 400 Hz
        private const val LONGEST_PERIOD = 229      // 70 Hz

        private val COSINE = FloatArray(WINDOW) { cos(2.0 * PI * it / WINDOW).toFloat() }

        /** Fades the window in and out, so that its edges don't add frequencies that aren't there. */
        private val FADE = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2.0 * PI * it / WINDOW)).toFloat() }

        /** Makes the sum of all steps equal to the mean square of the samples. */
        private val POWER_SCALE = 2f / (WINDOW * FADE.sumOf { (it * it).toDouble() }.toFloat())

        private val FADE_CORRELATION = FloatArray(LONGEST_PERIOD + 1) { period ->
            var sum = 0.0
            for (i in 0 until WINDOW - period) sum += FADE[i].toDouble() * FADE[i + period]
            (sum / FADE.sumOf { (it * it).toDouble() }).toFloat()
        }
    }
}
