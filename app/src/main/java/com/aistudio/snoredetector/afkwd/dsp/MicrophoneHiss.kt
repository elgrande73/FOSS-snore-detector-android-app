package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.abs

/**
 * Finds out how sensitive the microphone is, so that the dB shown are about right on every phone.
 *
 * The same sound can arrive 20 dB louder on one phone than on another. But all small microphones hiss
 * about as loud as a sound of 30 dB(A), and in a quiet room there is nothing else above 2.4 kHz. So
 * the quietest level that ever arrives there shows how much the phone amplifies. A fan or rain would
 * mislead it, but they are not equally strong at all frequencies, as hiss is.
 *
 * @param known the [level] found earlier with the same microphone.
 */
class MicrophoneHiss(known: Float? = null) {
    /** Quietest hiss so far in dB of a phone that follows Android's recommendation. Null if unknown. */
    var level: Float? = known
        private set

    /** What to add to a measured level, in dB. 0 while the hiss is unknown. */
    val correction: Float
        get() = level?.let { (TYPICAL - it).coerceIn(-MAX_REDUCTION, MAX_INCREASE) } ?: 0f

    /** Another microphone took over; [known] is what was found out about it earlier. */
    fun switchTo(known: Float?) {
        level = known
    }

    /** @param background power per band when nothing happens, relative to full scale. */
    fun update(background: FloatArray) {
        val lower = average(background, LOWER_BANDS)
        val upper = average(background, UPPER_BANDS)
        val now = (lower + upper) / 2
        if (abs(lower - upper) > MAX_DIFFERENCE || now < DIGITAL_SILENCE) return
        level = minOf(level ?: now, now)
    }

    /** Level that this part of the hiss would have if it filled all frequencies up to 8 kHz. */
    private fun average(background: FloatArray, bands: IntRange): Float {
        var sum = 0f
        for (band in bands) sum += decibels(background[band] / Bands.WIDTH_HZ[band] * SpectrumAnalyzer.SAMPLE_RATE / 2)
        return sum / (bands.last - bands.first + 1) + LevelScale.FULL_SCALE_DB
    }

    companion object {
        /** Below this it is not hiss but the rounding of the samples, for example after noise suppression. */
        const val DIGITAL_SILENCE = 18f

        /** 2.4 to 3.5 kHz and 4.3 to 6.6 kHz. */
        private val LOWER_BANDS = 14..15
        private val UPPER_BANDS = 17..18

        /** Hiss of 30 dB(A) as [RoomBackground] sees it. */
        private const val TYPICAL = 31.3f
        private const val MAX_DIFFERENCE = 3f
        private const val MAX_REDUCTION = 20f
        private const val MAX_INCREASE = 8f
    }
}
