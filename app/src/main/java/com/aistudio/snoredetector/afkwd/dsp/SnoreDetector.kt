package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.abs
import kotlin.math.ln

/**
 * Decides which sounds are snores. A sound counts when it
 * 1. is loud enough compared with the room ([DetectionConfig.minLoudness]),
 * 2. sounds like a snore ([DetectionConfig.minLikeness], see [SnoreLikeness]) and
 * 3. belongs to a series, as breathing makes it ([DetectionConfig.minSeries]): similar sounds in a
 *    row, each of which starts within [NEXT_SECONDS] seconds of the one before.
 *
 * As soon as a series is long enough, all of its sounds count, the first ones too. Nothing waits
 * for a fixed time. The three values of a sound don't depend on the settings, so it is easy to see
 * afterwards what other settings would have done. Knows nothing about Android, so recordings can be
 * run through it in a test.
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
    private var judgedBy = config

    /** See [SoundSplitter.level]. */
    val level: Float get() = splitter.level
    val roomLevel: Float get() = splitter.roomLevel
    val aboveRoom: Float get() = splitter.aboveRoom

    /** The last sound that ended, whether a snore or not. */
    var lastSound: Sound? = null
        private set

    /** The sound that is going on, judged by what was heard of it so far. */
    fun soundSoFar(): Sound? = if (isPaused) null else splitter.soundSoFar()?.also(::findSeries)

    /**
     * Takes in the next [count] samples; [endMillis] is when the last of them was recorded.
     * @param isPaused only follow the level and ignore every sound.
     */
    fun process(samples: ShortArray, count: Int, endMillis: Long, isPaused: Boolean = false) {
        this.isPaused = isPaused
        if (config != judgedBy) {
            // Whoever lowers a limit while monitoring sees at once that the last sounds count
            judgedBy = config
            recent.forEach(::judge)
        }
        splitter.process(samples, count, endMillis)
        while (recent.isNotEmpty() && isSettled(recent.first(), endMillis)) settle(recent.removeFirst())
    }

    /** Whether no other sound can follow [sound] directly, and nothing can change its series any more. */
    private fun isSettled(sound: Sound, now: Long) = now - sound.startMillis > NEXT_OVER_MILLIS &&
        (sound.series >= LONGEST_SERIES || now - sound.seriesEndMillis > NEXT_OVER_MILLIS)

    /** Snores that were confirmed since the last call, oldest first. */
    fun takeSnores(): List<Sound> = take(confirmed).sortedBy { it.startMillis }

    /** Sounds that nothing can change any more, snores and others, oldest first. */
    fun takeSettled(): List<Sound> = take(settled)

    /** Ends the detection: whatever is not confirmed by now never will be. */
    fun finish() {
        recent.forEach(::settle)
        recent.clear()
    }

    private fun settle(sound: Sound) {
        sound.previous = null // or a whole night of sounds would hold on to each other
        settled += sound
    }

    private fun findSeries(sound: Sound) {
        val previous = recent.filter { isNext(it, sound) }.maxByOrNull { it.position }
        sound.previous = previous
        sound.position = (previous?.position ?: 0) + 1
        sound.series = sound.position
        sound.seriesEndMillis = sound.startMillis
    }

    private fun onSound(sound: Sound) {
        if (isPaused) return
        findSeries(sound)
        recent.addLast(sound)
        lastSound = sound
        // The series got longer for all that belong to it
        var member: Sound? = sound
        for (step in 0 until LONGEST_SERIES) {
            val current = member ?: break
            current.series = maxOf(current.series, sound.position)
            current.seriesEndMillis = sound.startMillis
            judge(current)
            member = current.previous
        }
    }

    private fun judge(sound: Sound) {
        if (sound.isSnore || !sound.meets(judgedBy)) return
        sound.isSnore = true
        confirmed += sound
    }

    private fun <T> take(list: ArrayList<T>): List<T> = if (list.isEmpty()) emptyList() else list.toList().also { list.clear() }

    companion object {
        /** How soon the next sound of a series has to start. Two slow breaths, or one that made no sound in between. */
        const val NEXT_SECONDS = 10

        /** The length of a series is followed up to here. No setting asks for more. */
        const val LONGEST_SERIES = 10

        /** Two sounds closer together than this are not two breaths. */
        private const val MIN_DISTANCE_MILLIS = 1600L
        private const val MAX_TONE_DIFFERENCE = 6f
        private const val MAX_LENGTH_RATIO = 1.7f

        /** After this time every sound that could follow another one has ended. */
        private const val NEXT_OVER_MILLIS = NEXT_SECONDS * 1000L + 11_000L

        /**
         * Whether [next] goes on with the series of [sound]: it is alike in tone and length, and comes
         * when a breath would. Loudness may differ, or the loudest snore of the night would not count.
         */
        fun isNext(sound: Sound, next: Sound): Boolean =
            next.startMillis - sound.startMillis in MIN_DISTANCE_MILLIS..NEXT_SECONDS * 1000L &&
                abs(ln(next.seconds / sound.seconds)) <= ln(MAX_LENGTH_RATIO) &&
                Bands.toneDifference(next.tone, 0, sound.tone, 0) <= MAX_TONE_DIFFERENCE
    }
}
