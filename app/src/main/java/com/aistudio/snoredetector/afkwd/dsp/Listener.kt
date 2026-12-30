package com.aistudio.snoredetector.afkwd.dsp

import java.util.concurrent.Future

/** Who judges how much a sound is like a snore, and how often it is repeated. See "Who listens" in CONCEPT.md. */
enum class Listener(/** Whether the network has a say. */ val usesNetwork: Boolean) {
    /** The rules of [SnoreLikeness] and [SeriesCounter]. */
    CLASSIC(false),

    /** Both of them. On the screens "Classic + AI". */
    TOGETHER(true),

    /** Only the network. On the screens "AI only". */
    TRAINED_EAR(true);

    /**
     * Whole numbers, rounded down, because that is how a night is stored. So a sound is worth the same while it is
     * heard and whenever somebody looks at that night again.
     *
     * @param ear null if the network has not heard the sound. Then Classic judges it
     */
    fun judge(classic: Opinion, ear: Opinion?): Opinion = when {
        ear == null || this == CLASSIC -> classic
        this == TRAINED_EAR -> ear
        else -> Opinion((2 * ear.likeness + classic.likeness) / 3, (2 * ear.series + classic.series) / 3)
    }
}

/** What somebody who listens says about a sound: how much it is like a snore in percent, and how many of them come in a row. */
data class Opinion(val likeness: Int, val series: Int)

/** What the network says about a single sound. */
data class Hearing(
    /** How much it is like a snore, in percent. */
    val likeness: Int,
    /** What it is instead, if the network is sure. Only explains, and never decides. */
    val word: SoundWord? = null
) {
    companion object {
        /** From this likeness on, the network takes a sound for snoring. No setting changes that. */
        const val SNORING = 55
    }
}

/** What a sound can be that is no snore: only what the network recognizes often enough. See ARCHITECTURE.md. */
enum class SoundWord { TALKING, BREATHING, COUGHING, NOISE, MOVEMENT }

/** A neural network that listens to single sounds. It needs a moment, so its answers come later. */
fun interface Ear {
    /**
     * @param windows the sound in pieces of [EarWindows.SIZE] samples
     * @return null in the end if the network could not listen
     */
    fun listen(windows: List<FloatArray>): Future<Hearing?>
}

/** Whether the network takes this sound for snoring as well as [before], and it comes when a breath would. */
fun HeardSound.goesOnWith(before: HeardSound): Boolean = startMillis / 100 - before.startMillis / 100 <= BREATH_SECONDS * 10

/** Whether the network takes this sound for snoring. */
val HeardSound.isSnoringForNetwork: Boolean get() = (hearing?.likeness ?: 0) >= Hearing.SNORING

/**
 * How many sounds in a row the network takes for snoring, for each of these sounds. In contrast to [SeriesCounter],
 * they don't have to be alike, because the network has already told that they are snores.
 *
 * @receiver sounds in the order in which they began, heard without a pause
 */
fun List<HeardSound>.inARow(): IntArray {
    val counts = IntArray(size) { 1 }
    val row = ArrayList<Int>()
    fun finish() = row.forEach { counts[it] = minOf(row.size, SeriesCounter.LONGEST_SERIES) }
    for ((index, sound) in withIndex()) {
        if (!sound.isSnoringForNetwork) continue
        if (row.isNotEmpty() && !sound.goesOnWith(this[row.last()])) {
            finish()
            row.clear()
        }
        row += index
    }
    finish()
    return counts
}

/** The same as [inARow] while sounds are heard one after the other. */
internal class RowCounter {
    /** Only as many as can still get a higher number. */
    private val row = ArrayList<Sound>()

    fun add(sound: Sound) {
        if (!sound.isSnoringForNetwork) return
        if (row.isNotEmpty() && !sound.goesOnWith(row.last())) row.clear()
        row += sound
        for (member in row) {
            member.inARow = maxOf(member.inARow, minOf(row.size, SeriesCounter.LONGEST_SERIES))
            member.rowEndMillis = sound.startMillis
        }
        if (row.size > SeriesCounter.LONGEST_SERIES) row.removeAt(0)
    }

    fun clear() = row.clear()
}
