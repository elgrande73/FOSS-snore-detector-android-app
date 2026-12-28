package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.abs
import kotlin.math.ln

/**
 * Decides which sounds are snores. A sound counts when it
 * 1. is loud enough compared with the room ([DetectionConfig.minLoudness]),
 * 2. sounds like a snore ([DetectionConfig.minLikeness], see [SnoreLikeness]) and
 * 3. comes back like breathing does ([DetectionConfig.minRepeats]): enough similar sounds, up to
 *    [REPEAT_SECONDS] seconds before or after it.
 *
 * The three values of a sound don't depend on the settings, so it is easy to see afterwards what
 * other settings would have done. Because of the third one, a snore is only confirmed once others
 * have followed. Knows nothing about Android, so recordings can be run through it in a test.
 */
class SnoreDetector(
    @Volatile var config: DetectionConfig = DetectionConfig(),
    val hiss: MicrophoneHiss = MicrophoneHiss()
) {
    private val splitter = SoundSplitter(hiss, ::onSound)
    private val recent = ArrayDeque<Sound>()
    private val confirmed = ArrayList<Sound>()
    private val settled = ArrayList<Sound>()
    private var isPaused = false

    /** See [SoundSplitter.level]. */
    val level: Float get() = splitter.level
    val roomLevel: Float get() = splitter.roomLevel
    val aboveRoom: Float get() = splitter.aboveRoom

    /** The last sound that ended, whether a snore or not. */
    var lastSound: Sound? = null
        private set

    /**
     * Takes in the next [count] samples; [endMillis] is when the last of them was recorded.
     * @param isPaused only follow the level and ignore every sound.
     */
    fun process(samples: ShortArray, count: Int, endMillis: Long, isPaused: Boolean = false) {
        this.isPaused = isPaused
        splitter.process(samples, count, endMillis)
        while (recent.isNotEmpty() && endMillis - recent.first().startMillis > SETTLED_MILLIS) {
            settled += recent.removeFirst()
        }
    }

    /** Snores that were confirmed since the last call, oldest first. They can be up to 40 seconds old. */
    fun takeSnores(): List<Sound> = take(confirmed).sortedBy { it.startMillis }

    /** Sounds that nothing can change any more, snores and others, oldest first. */
    fun takeSettled(): List<Sound> = take(settled)

    /** Ends the detection: whatever is not confirmed by now never will be. */
    fun finish() {
        settled += recent
        recent.clear()
    }

    private fun onSound(sound: Sound) {
        if (isPaused) return
        for (other in recent) if (isRepetition(sound, other)) {
            sound.repeats++
            other.repeats++
        }
        recent.addLast(sound)
        lastSound = sound
        val config = config
        for (candidate in recent) if (!candidate.isSnore && candidate.meets(config)) {
            candidate.isSnore = true
            confirmed += candidate
        }
    }

    private fun <T> take(list: ArrayList<T>): List<T> = if (list.isEmpty()) emptyList() else list.toList().also { list.clear() }

    companion object {
        const val REPEAT_SECONDS = 30

        /** Two sounds closer together than this are not two breaths. */
        private const val MIN_DISTANCE_MILLIS = 1600L
        private const val MAX_TONE_DIFFERENCE = 5f
        private const val MAX_LENGTH_RATIO = 2.5f
        private const val MAX_LEVEL_DIFFERENCE = 12f

        /** After this time every sound that could be a repetition has ended. */
        private const val SETTLED_MILLIS = REPEAT_SECONDS * 1000L + 11_000L

        /** Whether two sounds are alike and at a distance that fits breathing. */
        fun isRepetition(a: Sound, b: Sound): Boolean =
            abs(a.startMillis - b.startMillis) in MIN_DISTANCE_MILLIS..REPEAT_SECONDS * 1000L &&
                abs(a.averageLevel - b.averageLevel) <= MAX_LEVEL_DIFFERENCE &&
                abs(ln(a.seconds / b.seconds)) <= ln(MAX_LENGTH_RATIO) &&
                Bands.toneDifference(a.tone, 0, b.tone, 0) <= MAX_TONE_DIFFERENCE
    }
}
