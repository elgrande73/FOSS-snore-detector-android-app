package com.aistudio.snoredetector.afkwd.dsp

/** A stretch of sound, when it began, and the position in [AudioHistory] at which it goes on. */
class SoundPiece(val startMillis: Long, val samples: ShortArray, val end: Long)

/**
 * Keeps the last minutes of sound, because it only turns out later whether something was snoring.
 *
 * Positions count samples from the beginning, so that two pieces join without a gap.
 */
class AudioHistory(seconds: Int = DECIDED_SECONDS) {
    private val samples = ShortArray(seconds * SpectrumAnalyzer.SAMPLE_RATE)

    /** The position behind the last sample. */
    var written = 0L
        private set

    /** The position of the first sample that is still there. */
    val oldest: Long get() = maxOf(0L, written - samples.size)

    /** When the last sample was recorded. */
    var endMillis = 0L
        private set

    fun add(buffer: ShortArray, count: Int, endMillis: Long) {
        for (i in 0 until count) samples[((written + i) % samples.size).toInt()] = buffer[i]
        written += count
        this.endMillis = endMillis
    }

    fun position(millis: Long) = written - (endMillis - millis) * SpectrumAnalyzer.SAMPLE_RATE / 1000

    /** The sound between two positions, or what is there of it. */
    fun cut(from: Long, to: Long): SoundPiece {
        val first = from.coerceIn(oldest, written)
        val end = to.coerceIn(first, written)
        return SoundPiece(
            startMillis = endMillis - (written - first) * 1000 / SpectrumAnalyzer.SAMPLE_RATE,
            samples = ShortArray((end - first).toInt()) { samples[((first + it) % samples.size).toInt()] },
            end = end
        )
    }
}
