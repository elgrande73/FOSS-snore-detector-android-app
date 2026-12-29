package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.sqrt

/**
 * What the scores of YAMNet say about a sound. The network gives one from 0 to 1 to each of 521 kinds of sounds, and
 * they are no probabilities. How the numbers here were found is in ARCHITECTURE.md.
 */
object Yamnet {
    const val CLASSES = 521
    private const val SNORING = 38

    /** @param scores the highest one of every kind in all windows of the sound */
    fun hearing(scores: FloatArray): Hearing {
        val snoring = scores[SNORING]
        val (kind, score) = Kind.entries.map { it to it.score(scores) }.maxBy { it.second }
        return Hearing(
            // The fourth root spreads the low scores, which many real snores have. With it, 55% means the same as for Classic
            likeness = (100 * sqrt(sqrt(snoring.coerceIn(0f, 1f)))).toInt(),
            word = kind.word.takeIf { score >= kind.limit && score >= snoring }
        )
    }

    /**
     * Kinds that belong together, as positions in the list of the network. Those without a word compete with the
     * others, but the network confuses them too often: quiet snoring sounds like a purring cat to it, and an echo like music.
     */
    private enum class Kind(val word: SoundWord?, /** From this score on, the word is right often enough. */ val limit: Float, vararg val classes: IntRange) {
        TALKING(SoundWord.TALKING, 0.7f, 0..18, 63..65),
        CRYING(null, 1f, 19..22),
        COUGHING(SoundWord.COUGHING, 0.5f, 42..45),
        EATING(null, 1f, 49..54),
        BREATHING(SoundWord.BREATHING, 0.3f, 23..23, 36..37, 39..40),
        ANIMAL(null, 1f, 67..131),
        MUSIC(null, 1f, 24..32, 132..276),
        NOISE(SoundWord.NOISE, 0.7f, 277..289, 294..347, 361..371, 376..376, 398..398, 403..409, 412..419, 438..446, 482..482, 490..490),
        MOVEMENT(
            SoundWord.MOVEMENT, 0.5f, 46..48, 348..360, 372..373, 377..381, 400..402, 453..455, 460..463, 467..474, 479..481, 483..483, 485..485
        );

        fun score(scores: FloatArray): Float {
            val highest = classes.maxOf { range -> range.maxOf { scores[it] } }
            return if (this == MUSIC && highest < FAINT_MUSIC) 0f else highest
        }
    }

    /** The network hears a little music in almost everything. */
    private const val FAINT_MUSIC = 0.3f
}
