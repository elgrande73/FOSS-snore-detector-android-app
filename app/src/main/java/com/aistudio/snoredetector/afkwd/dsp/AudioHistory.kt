package com.aistudio.snoredetector.afkwd.dsp

/** Keeps the last 80 seconds of sound, so that a recording can be cut out after its sound was judged. */
class AudioHistory(seconds: Int = 80) {
    private val samples = ShortArray(seconds * SpectrumAnalyzer.SAMPLE_RATE)
    private var written = 0L
    private var endMillis = 0L

    fun add(buffer: ShortArray, count: Int, endMillis: Long) {
        for (i in 0 until count) samples[((written + i) % samples.size).toInt()] = buffer[i]
        written += count
        this.endMillis = endMillis
    }

    /** The sound between two moments, or what is left of it. */
    fun cut(fromMillis: Long, toMillis: Long): ShortArray {
        val from = position(fromMillis).coerceIn(maxOf(0L, written - samples.size), written)
        val to = position(toMillis).coerceIn(from, written)
        return ShortArray((to - from).toInt()) { samples[((from + it) % samples.size).toInt()] }
    }

    /** Whether everything since [millis] is still there. */
    fun reachesBackTo(millis: Long): Boolean = position(millis) >= written - samples.size

    private fun position(millis: Long) = written - (endMillis - millis) * SpectrumAnalyzer.SAMPLE_RATE / 1000
}
