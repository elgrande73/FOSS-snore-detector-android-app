package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.abs
import kotlin.math.ln

/**
 * Counts how many similar sounds follow each other, as breathing makes them ([Sound.alike]). This is how Classic listens. The
 * count grows for all sounds of a series, also for those that are over. It does not depend on any
 * setting, so it is easy to see afterwards what other settings would have done.
 */
class SeriesCounter {
    /** Sounds whose series can still become longer. */
    private val recent = ArrayDeque<Sound>()

    fun add(sound: Sound) {
        val previous = recent.filter { isNext(it, sound) }.maxByOrNull { it.position }
        sound.previous = previous
        sound.position = (previous?.position ?: 0) + 1
        sound.alike = sound.position
        recent.addLast(sound)
        // The series got longer for all that belong to it
        var member: Sound? = sound
        for (step in 0 until LONGEST_SERIES) {
            val current = member ?: break
            current.alike = maxOf(current.alike, sound.position)
            current.seriesEndMillis = sound.startMillis
            member = current.previous
        }
    }

    /** Lets go of what is over, or a whole night of sounds would hold on to each other. */
    fun forget(now: Long) {
        while (recent.isNotEmpty() && isSettled(recent.first(), now)) recent.removeFirst().previous = null
    }

    companion object {
        /** The length of a series is followed up to here. No setting asks for more. */
        const val LONGEST_SERIES = 10

        /** Two sounds closer together than this are not two breaths. */
        private const val MIN_DISTANCE_MILLIS = 1600L
        private const val MAX_TONE_DIFFERENCE = 6f
        private const val MAX_LENGTH_RATIO = 1.7f

        /** After this time every sound that could follow another one has ended. */
        private const val NEXT_OVER_MILLIS = BREATH_SECONDS * 1000L + SoundSplitter.LONGEST_MILLIS

        /** Whether no other sound can follow [sound] directly, and nothing can change its series any more. */
        fun isSettled(sound: Sound, now: Long) = now - sound.startMillis > NEXT_OVER_MILLIS &&
            (sound.alike >= LONGEST_SERIES || now - sound.seriesEndMillis > NEXT_OVER_MILLIS) &&
            // The same for the network, if it has a say
            (!sound.listener.usesNetwork || sound.inARow >= LONGEST_SERIES || now - sound.rowEndMillis > NEXT_OVER_MILLIS)

        /**
         * Whether [next] goes on with the series of [sound]: it is alike in tone and length, and comes
         * when a breath would. Loudness may differ, or the loudest snore of the night would not count.
         */
        fun isNext(sound: Sound, next: Sound): Boolean =
            next.startMillis - sound.startMillis in MIN_DISTANCE_MILLIS..BREATH_SECONDS * 1000L &&
                abs(ln(next.seconds / sound.seconds)) <= ln(MAX_LENGTH_RATIO) &&
                Bands.toneDifference(next.tone, 0, sound.tone, 0) <= MAX_TONE_DIFFERENCE
    }
}
