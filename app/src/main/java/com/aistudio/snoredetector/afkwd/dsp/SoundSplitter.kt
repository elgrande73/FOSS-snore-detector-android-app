package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.abs

/**
 * Cuts the running sound into single [Sound]s, such as one snore, one word or one creak.
 *
 * A sound starts when it rises [START_DB] above the background and ends when it has fallen back or
 * dropped far below its own loudest moment for a quarter of a second.
 *
 * None starts in the first second. Many microphones begin with silence, a click or by fading in. If that
 * was taken for the room, the room itself would sound like something that begins.
 */
class SoundSplitter(private val hiss: MicrophoneHiss, private val onSound: (Sound) -> Unit) {
    private val spectrum = SpectrumAnalyzer()
    private var background = RoomBackground()
    private val window = FloatArray(SpectrumAnalyzer.WINDOW)
    private var windowFill = 0

    // The last 16 seconds, one entry per 32 ms step
    private val excess = FloatArray(KEPT_STEPS * Bands.COUNT)
    private val above = FloatArray(KEPT_STEPS)
    private val pitch = FloatArray(KEPT_STEPS)
    private val room = FloatArray(KEPT_STEPS)
    private val share = FloatArray(Bands.COUNT)

    private var step = 0L
    private var isInSound = false
    private var start = 0L
    private var lastLoud = 0L
    private var previousEnd = 0L
    private var loudest = 0f
    private var quietest = Float.MAX_VALUE

    /** How long it takes until the microphone has settled, and for how much silence to wait before that. In steps. */
    private var settling = SETTLING_STEPS
    private var patience = LONGEST_SILENCE_STEPS

    /** Level of the last step and of the background, in dB relative to full scale. */
    var level = MIN_LEVEL
        private set
    var roomLevel = MIN_LEVEL
        private set

    /** How far the last step was above the background, in dB. */
    val aboveRoom: Float get() = if (settling > 0 || step == 0L) 0f else above[index(step - 1)]

    /**
     * Takes in the next [count] samples.
     * @param endMillis when the last of them was recorded.
     */
    fun process(samples: ShortArray, count: Int, endMillis: Long) {
        for (i in 0 until count) {
            window[windowFill++] = samples[i] / 32768f
            if (windowFill == SpectrumAnalyzer.WINDOW) {
                analyzeStep(endMillis - (count - 1 - i) * 1000L / SpectrumAnalyzer.SAMPLE_RATE)
                window.copyInto(window, 0, SAMPLES_PER_STEP, SpectrumAnalyzer.WINDOW)
                windowFill = SpectrumAnalyzer.WINDOW - SAMPLES_PER_STEP
            }
        }
    }

    /** The microphone starts again, or another one does. What was going on is over, and the room has to be found again. */
    fun restart() {
        background = RoomBackground()
        settling = SETTLING_STEPS
        patience = LONGEST_SILENCE_STEPS
        isInSound = false
        quietest = Float.MAX_VALUE
        previousEnd = step
    }

    private fun analyzeStep(endMillis: Long) {
        spectrum.analyze(window)
        val soundPower = Bands.loudness(spectrum.bands, 0)
        level = decibels(soundPower)
        if (settling > 0) {
            // Headsets that suppress noise are silent between two sounds. So after a while, silence is the room
            if (level < SILENCE && patience > 0) patience-- else settling--
            roomLevel = maxOf(level, decibels(Bands.loudness(Bands.QUIETEST, 0)))
            return
        }
        background.update(spectrum.bands, hiss)
        val now = index(step)
        val offset = now * Bands.COUNT
        for (band in 0 until Bands.COUNT) {
            val rest = maxOf(spectrum.bands[band] - BACKGROUND_MARGIN * background.bands[band], 0f)
            excess[offset + band] = rest
            share[band] = if (rest > 0f) rest / spectrum.bands[band] else 0f
        }
        val roomPower = Bands.loudness(background.bands, 0)
        roomLevel = decibels(roomPower)
        room[now] = roomPower
        above[now] = decibels(soundPower / roomPower)
        pitch[now] = if (above[now] >= END_DB) spectrum.pitchClarity(share) else 0f

        follow(above[now], endMillis)
        step++
    }

    private fun follow(db: Float, endMillis: Long) {
        if (!isInSound) {
            quietest = minOf(quietest, db)
            if (db >= START_DB && db >= quietest + RISE_DB) {
                isInSound = true
                start = step
                val limit = maxOf(END_DB, db - DROP_DB)
                while (start > maxOf(previousEnd, step - KEPT_STEPS / 2) && above[index(start - 1)] >= limit) start--
                loudest = db
                lastLoud = step
            }
            return
        }
        loudest = maxOf(loudest, db)
        if (db >= maxOf(END_DB, loudest - DROP_DB)) lastLoud = step
        if (step - lastLoud >= END_STEPS || step - start >= MAX_STEPS) {
            isInSound = false
            quietest = db
            previousEnd = lastLoud + 1
            if (previousEnd - start >= MIN_STEPS) onSound(measure(start, (previousEnd - start).toInt(), step, endMillis))
        }
    }

    /** @param now a step that ended at [endMillis]. */
    private fun measure(first: Long, length: Int, now: Long, endMillis: Long): Sound {
        val power = FloatArray(length) { Bands.loudness(excess, index(first + it) * Bands.COUNT) + TINY }
        val levels = FloatArray(length) { decibels(power[it]) }
        // Only the loud part describes the sound: its fading in and out is mostly room
        val smooth = FloatArray(length) { i ->
            var sum = 0f
            val from = maxOf(0, i - 2)
            val to = minOf(length - 1, i + 2)
            for (k in from..to) sum += power[k]
            decibels(sum / (to - from + 1))
        }
        val limit = smooth.max() - CORE_DB
        val isCore = BooleanArray(length) { smooth[it] >= limit }

        val tone = FloatArray(Bands.COUNT)
        var pitchSum = 0f
        var coreSteps = 0
        for (i in 0 until length) if (isCore[i]) {
            val at = index(first + i)
            for (band in 0 until Bands.COUNT) tone[band] += excess[at * Bands.COUNT + band]
            pitchSum += pitch[at]
            coreSteps++
        }
        var deep = 0f
        var all = TINY
        for (band in Bands.FIRST_TONE_BAND until Bands.COUNT) {
            all += tone[band]
            if (band <= Bands.LAST_DEEP_BAND) deep += tone[band]
        }

        val levelChange = average(length, isCore, 2, UNKNOWN_LEVEL_CHANGE) { a, b -> abs(levels[a] - levels[b]) }
        val toneChange = average(length, isCore, 4, UNKNOWN_TONE_CHANGE) { a, b ->
            Bands.toneDifference(excess, index(first + a) * Bands.COUNT, excess, index(first + b) * Bands.COUNT)
        }
        val averageLevel = decibels(power.average().toFloat())
        val loudness = (0 until length).maxOf { above[index(first + it)] }
        val startMillis = endMillis - (now - first + 1) * MILLIS_PER_STEP
        return Sound(
            startMillis = startMillis,
            seconds = length * MILLIS_PER_STEP / 1000f,
            loudness = loudness,
            averageLevel = averageLevel,
            loudestLevel = maxOf(levels.max(), averageLevel),
            measures = SoundMeasures(levelChange, toneChange, pitchSum / maxOf(1, coreSteps), deep / all),
            tone = tone
        )
    }

    /** Averages [difference] over all pairs of steps that are [distance] apart and both in the loud part. */
    private inline fun average(length: Int, isCore: BooleanArray, distance: Int, ifNone: Float, difference: (Int, Int) -> Float): Float {
        var sum = 0f
        var pairs = 0
        for (i in distance until length) if (isCore[i] && isCore[i - distance]) {
            sum += difference(i, i - distance)
            pairs++
        }
        return if (pairs == 0) ifNone else sum / pairs
    }

    private fun index(step: Long) = (step % KEPT_STEPS).toInt()

    companion object {
        const val SAMPLES_PER_STEP = SpectrumAnalyzer.WINDOW / 2
        const val MILLIS_PER_STEP = 1000L * SAMPLES_PER_STEP / SpectrumAnalyzer.SAMPLE_RATE

        /** A sound has to rise this far above the background to be looked at. */
        const val START_DB = 6f

        /** No sound is longer, together with the moment until it is certain that it is over. */
        const val LONGEST_MILLIS = 11_000L

        private const val SETTLING_STEPS = 31           // 1 s
        private const val LONGEST_SILENCE_STEPS = 156   // 5 s
        private const val SILENCE = MicrophoneHiss.DIGITAL_SILENCE - LevelScale.FULL_SCALE_DB

        private const val MIN_LEVEL = -100f
        private const val END_DB = 3f
        private const val DROP_DB = 14f
        private const val RISE_DB = 4f
        private const val CORE_DB = 12f
        private const val END_STEPS = 8             // 256 ms
        private const val MIN_STEPS = 5             // 160 ms
        private const val MAX_STEPS = 312           // 10 s
        private const val KEPT_STEPS = 512
        private const val BACKGROUND_MARGIN = 1.5f
        private const val TINY = 1e-14f

        // For sounds too short to compare two moments
        private const val UNKNOWN_LEVEL_CHANGE = 10f
        private const val UNKNOWN_TONE_CHANGE = 30f
    }
}
