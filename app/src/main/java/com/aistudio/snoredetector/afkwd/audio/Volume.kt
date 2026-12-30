package com.aistudio.snoredetector.afkwd.audio

import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sign

/**
 * How much a recording is raised to be listened to, see "How loud it plays" in CONCEPT.md. Every block of [BLOCK] samples
 * has a gain of its own, in the steps that AAC has for it. So such a block only gets another number in its head, and
 * nothing is compressed again.
 */
object Volume {
    /** As many samples as a block of AAC has: 64 ms. */
    const val BLOCK = 1024

    /** A quarter of a power of two. */
    const val STEP_DB = 1.505f

    /** The level of a block without sound. */
    const val SILENT = -200f

    /** The room becomes a soft hiss. Music is about 15 dB louder. */
    private const val ROOM_DB = -29f

    /** The loudest blocks. Their peaks are about 12 dB above their level, so they just fit. */
    private const val LOUDEST_DB = -13f
    private const val MOST_STEPS = 27

    /** 4 seconds, about a breath. The gain already falls in the stretch before a loud one, and doesn't go up and down with every snore. */
    private const val STRETCH = 64

    /** So it changes by 12 dB per second, and through all steps within one stretch. */
    private const val BLOCKS_PER_STEP = 2

    /**
     * @param levels of the blocks of a recording, in dB below the loudest sound there can be
     * @return by how many steps every one of them is raised
     */
    fun plan(levels: FloatArray): IntArray {
        val heard = levels.filter { it > SILENT / 2 }.sorted()
        if (heard.isEmpty()) return IntArray(levels.size)
        val forRoom = ROOM_DB - heard[heard.size / 10]
        val loudest = (levels.indices step STRETCH).map { from -> (from until minOf(from + STRETCH, levels.size)).maxOf { levels[it] } }
        val goals = loudest.indices.map { i ->
            val around = loudest.subList(maxOf(0, i - 1), minOf(i + 2, loudest.size)).max()
            (minOf(forRoom, LOUDEST_DB - around) / STEP_DB).toInt().coerceIn(0, MOST_STEPS)
        }
        var steps = goals.first()
        return IntArray(levels.size) { i ->
            if (i % BLOCKS_PER_STEP == 0) steps += (goals[i / STRETCH] - steps).sign
            steps
        }
    }

    /** How loud [count] samples are. @param power the sum of their squares */
    fun level(power: Double, count: Int): Float = if (power <= 0.0) SILENT else (10 * log10(power / count / (32_768.0 * 32_768.0))).toFloat()

    /** What the samples are multiplied with. */
    fun factor(steps: Int): Float = 10f.pow(steps * STEP_DB / 20)
}
