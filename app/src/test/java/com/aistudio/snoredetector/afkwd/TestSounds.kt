package com.aistudio.snoredetector.afkwd

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Artificial bedroom sounds for tests. Levels are in dB(A) as the app shows them, for a microphone
 * that is as sensitive as Android recommends.
 */
class TestSounds(seconds: Double, private val room: Double = 30.0, seed: Int = 1) {
    private val random = Random(seed)
    private val sound = DoubleArray((seconds * RATE).toInt()).also { all ->
        // Hiss is heard nearly as loud as it is, so its level needs no correction
        val amplitude = amplitude(room)
        for (i in all.indices) all[i] = gaussian() * amplitude
    }

    /** Deep noise that swells and fades like a snore. */
    fun snore(at: Double, seconds: Double = 1.3, level: Double = 48.0) = apply {
        val tone = DoubleArray((seconds * RATE).toInt())
        repeat(80) { tone.addSine(hz = 90 + random.nextDouble().pow(1.5) * 800, phase = random.nextDouble() * 2 * PI, amount = 1 / 6.3) }
        add(at, tone.size, level + 5) { i, x -> sqrt(sin(PI * x)) * tone[i] }
    }

    /** Snores every [period] seconds from [from] to [to]. */
    fun snoring(from: Double, to: Double, period: Double = 4.0, level: Double = 48.0) = apply {
        var at = from
        while (at < to) {
            snore(at, 1.2 + random.nextDouble() * 0.3, level + random.nextDouble() * 3)
            at += period + random.nextDouble() * 0.4
        }
    }

    /** Four syllables per second, each with its own pitch and vowel. */
    fun speech(from: Double, to: Double, level: Double = 50.0) = apply {
        var at = from
        while (at < to) {
            val pitch = 110 + random.nextDouble() * 60
            val vowel = 300 + random.nextDouble() * 1500
            val tone = DoubleArray(((0.12 + random.nextDouble() * 0.12) * RATE).toInt())
            for (n in 1..20) tone.addSine(pitch * n, phase = 0.0, amount = 1 / (1 + ((pitch * n - vowel) / 300).pow(2)))
            add(at, tone.size, level + 6 * random.nextDouble()) { i, x -> sin(PI * x) * tone[i] }
            at += 0.22 + random.nextDouble() * 0.12 + if (random.nextInt(9) == 0) 0.8 else 0.0
        }
    }

    /** One hummed note with overtones. */
    fun hum(from: Double, seconds: Double, level: Double = 50.0) = apply {
        val tone = DoubleArray((seconds * RATE).toInt())
        for (n in 1..5) tone.addSine(160.0 * n, phase = 0.0, amount = 1 / 1.2 / n)
        add(from, tone.size, level + 3) { i, x -> sin(PI * x).pow(0.3) * tone[i] }
    }

    /** Short noise that starts suddenly, such as a blanket that moves or, louder, a cough. */
    fun rustle(at: Double, seconds: Double, level: Double = 50.0) = apply {
        add(at, (seconds * RATE).toInt(), level) { _, x -> gaussian() * (1 - x).pow(1.5) }
    }

    /** A steady noise, such as a fan. */
    fun fan(from: Double, level: Double) = apply {
        val amplitude = amplitude(level)
        for (i in (from * RATE).toInt() until sound.size) sound[i] += gaussian() * amplitude
    }

    /** Nearly inaudible, but strong: traffic or a heating system far away. */
    fun rumble(unweightedDb: Double) = apply {
        for (i in sound.indices) sound[i] += amplitude(unweightedDb + 3) * sin(2 * PI * 25 * i / RATE) * (1 + 0.3 * cos(i / 9000.0))
    }

    /** @param gainDb how much more sensitive the microphone is than recommended. */
    fun samples(gainDb: Double = 0.0): ShortArray {
        val gain = 10.0.pow(gainDb / 20) * 32768
        return ShortArray(sound.size) { (sound[it] * gain).roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /** @param wave by the number of the sample, and by how much of the sound is over, from 0 to 1. */
    private inline fun add(at: Double, length: Int, level: Double, wave: (i: Int, x: Double) -> Double) {
        val start = (at * RATE).toInt()
        val amplitude = amplitude(level)
        for (i in 0 until minOf(length, sound.size - start)) sound[start + i] += amplitude * wave(i, i.toDouble() / length)
    }

    /** What sin() would give for every sample, only much faster. Most of the time of these tests goes into their sounds. */
    private fun DoubleArray.addSine(hz: Double, phase: Double, amount: Double) {
        val step = 2 * PI * hz / RATE
        val factor = 2 * cos(step)
        var before = sin(phase - step)
        var current = sin(phase)
        for (i in indices) {
            this[i] += amount * current
            val next = factor * current - before
            before = current
            current = next
        }
    }

    private fun gaussian(): Double {
        var sum = -6.0
        repeat(12) { sum += random.nextDouble() }
        return sum
    }

    companion object {
        const val RATE = 16000

        /** Amplitude of a sound with this level, relative to full scale. */
        private fun amplitude(db: Double) = 10.0.pow((db - 112.35) / 20)
    }
}
