package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.pow

/**
 * Follows how the room sounds when nothing happens, separately for every band.
 *
 * The background is what the sound falls back to again and again: every half second it notes the
 * quietest moment and then takes nearly the lowest of the last 25 seconds. A fan becomes part of the
 * background within that time, while snoring doesn't, because it is quiet between two breaths.
 */
class RoomBackground {
    private val smoothed = FloatArray(Bands.COUNT)
    private val lowest = FloatArray(Bands.COUNT)
    private val history = Array(Bands.COUNT) { FloatArray(BLOCKS) }
    private val sorted = FloatArray(BLOCKS)
    private var steps = 0
    private var next = 0
    private var filled = 0

    /** What the background really is, relative to full scale. */
    private val measured = FloatArray(Bands.COUNT)

    /** Power of the background per band, relative to full scale, and at least that of a very quiet bedroom. */
    val bands: FloatArray = Bands.QUIETEST.copyOf()

    /**
     * Takes in the band powers of the next 32 ms.
     * @param hiss learns from the background and tells how sensitive the microphone is.
     */
    fun update(sound: FloatArray, hiss: MicrophoneHiss) {
        for (band in 0 until Bands.COUNT) {
            if (steps == 0 && filled == 0) {
                smoothed[band] = sound[band]
                lowest[band] = sound[band]
            } else {
                smoothed[band] += SMOOTHING * (sound[band] - smoothed[band])
                if (smoothed[band] < lowest[band]) lowest[band] = smoothed[band]
            }
        }
        steps++
        if (steps == STEPS_PER_BLOCK) {
            steps = 0
            for (band in 0 until Bands.COUNT) {
                history[band][next] = lowest[band]
                lowest[band] = smoothed[band]
            }
            next = (next + 1) % BLOCKS
            if (filled < BLOCKS) filled++
            for (band in 0 until Bands.COUNT) {
                history[band].copyInto(sorted, 0, 0, filled)
                sorted.sort(0, filled)
                measured[band] = sorted[minOf(MAX_IGNORED, filled / 10)] * QUIETEST_TO_AVERAGE
            }
            hiss.update(measured)
        } else if (filled == 0) {
            for (band in 0 until Bands.COUNT) measured[band] = lowest[band] * QUIETEST_TO_AVERAGE
        } else {
            return
        }
        // An insensitive microphone delivers a quiet bedroom at a lower level
        val quietest = 10f.pow(-hiss.correction / 10)
        for (band in 0 until Bands.COUNT) bands[band] = maxOf(measured[band], Bands.QUIETEST[band] * quietest)
    }

    private companion object {
        const val SMOOTHING = 0.3f
        const val STEPS_PER_BLOCK = 16
        const val BLOCKS = 48

        /** The very lowest values can be accidents, such as a gap in the recording. */
        const val MAX_IGNORED = 4

        /** The quietest moments of a steady noise are below its average. */
        const val QUIETEST_TO_AVERAGE = 1.6f
    }
}
