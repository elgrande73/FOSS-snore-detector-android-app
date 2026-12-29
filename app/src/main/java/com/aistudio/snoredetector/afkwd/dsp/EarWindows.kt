package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.pow

/** Cuts a sound into what the network can listen to at once, always at the same level. */
object EarWindows {
    /** 0.975 seconds, as the network needs it. */
    const val SIZE = 15_600

    /** So much has to be there after a sound, or a short one can't be in the middle of its window. */
    const val MARGIN_MILLIS = 500L

    /** Of the room before and after a sound. */
    private const val EDGE = SpectrumAnalyzer.SAMPLE_RATE / 20

    /** The network hears best if the room is at this level, relative to full scale. Without this, it would be deaf on some phones. */
    private const val ROOM_LEVEL = -60f
    private const val MIN_GAIN_DB = -15f
    private const val MAX_GAIN_DB = 30f

    /** Where the windows of a sound between two positions begin: side by side, with the sound in the middle. */
    fun starts(from: Long, to: Long): List<Long> {
        val length = to - from + 2 * EDGE
        val count = ((length + SIZE - 1) / SIZE).toInt().coerceAtLeast(1)
        val middle = (from + to) / 2
        return if (count == 1) listOf(middle - SIZE / 2) else List(count) { middle - length / 2 + it * (length - SIZE) / (count - 1) }
    }

    /**
     * @param roomLevel of the room when the sound was heard, relative to full scale
     * @return nothing if [audio] is shorter than a window
     */
    fun cut(audio: AudioHistory, startMillis: Long, endMillis: Long, roomLevel: Float): List<FloatArray> {
        if (audio.written - audio.oldest < SIZE) return emptyList()
        val gain = 10f.pow((ROOM_LEVEL - roomLevel).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB) / 20f) / FULL_SCALE
        return starts(audio.position(startMillis), audio.position(endMillis)).map { start ->
            val samples = start.coerceIn(audio.oldest, audio.written - SIZE).let { audio.cut(it, it + SIZE).samples }
            FloatArray(SIZE) { (samples[it] * gain).coerceIn(-1f, 1f) }
        }
    }

    /**
     * The level of the room when a sound of a stored night was heard, found again in its recording: the loudest moment of
     * the sound is as loud there as it was then, and the night knows how far that rose above the room.
     *
     * @param loudness how far, in dB
     */
    fun roomLevel(audio: AudioHistory, startMillis: Long, endMillis: Long, loudness: Float, spectrum: SpectrumAnalyzer): Float {
        val samples = audio.cut(audio.position(startMillis), audio.position(endMillis + LATE_MILLIS)).samples
        val window = FloatArray(SpectrumAnalyzer.WINDOW)
        var loudest = 0f
        for (start in 0..samples.size - window.size step SoundSplitter.SAMPLES_PER_STEP) {
            for (i in window.indices) window[i] = samples[start + i] / FULL_SCALE
            spectrum.analyze(window)
            loudest = maxOf(loudest, Bands.loudness(spectrum.bands, 0))
        }
        // The level of a sound is only what rises above the room, see SoundSplitter
        val room = SoundSplitter.BACKGROUND_MARGIN * 10f.pow(-loudness / 10)
        return decibels(loudest * (1 - room).coerceAtLeast(0.1f)) - loudness
    }

    /**
     * A sound can end that much later than stored: its start and its length are rounded down, and an encoder adds a
     * moment of silence before a recording. Nothing as loud follows sooner, or it would be a part of the sound.
     */
    private const val LATE_MILLIS = 330

    private const val FULL_SCALE = 32_768f
}
