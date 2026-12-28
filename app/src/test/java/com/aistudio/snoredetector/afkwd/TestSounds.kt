package com.aistudio.snoredetector.afkwd

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Artificial bedroom sounds for tests. Levels are in dB(A) as the app shows them, for a microphone
 * that is as sensitive as Android recommends.
 */
class TestSounds(seconds: Double, private val room: Double = 30.0, seed: Int = 1) {
    private val random = Random(seed)
    private val sound = DoubleArray((seconds * RATE).toInt()).also { all ->
        // Hiss is heard nearly as loud as it is, so its level needs no correction
        for (i in all.indices) all[i] = gaussian() * amplitude(room)
    }

    /** Deep noise that swells and fades like a snore. */
    fun snore(at: Double, seconds: Double = 1.3, level: Double = 48.0) = apply {
        val parts = List(80) { Triple(90 + random.nextDouble().pow(1.5) * 800, random.nextDouble() * 2 * PI, 1.0) }
        add(at, seconds, level + 5) { t, x -> sin(PI * x).pow(0.5) * parts.sumOf { (hz, phase, _) -> sin(2 * PI * hz * t + phase) } / 6.3 }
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
            add(at, 0.12 + random.nextDouble() * 0.12, level + 6 * random.nextDouble()) { t, x ->
                sin(PI * x) * (1..20).sumOf { n -> sin(2 * PI * pitch * n * t) / (1 + ((pitch * n - vowel) / 300).pow(2)) }
            }
            at += 0.22 + random.nextDouble() * 0.12 + if (random.nextInt(9) == 0) 0.8 else 0.0
        }
    }

    /** One hummed note with overtones. */
    fun hum(from: Double, seconds: Double, level: Double = 50.0) = apply {
        add(from, seconds, level + 3) { t, x -> sin(PI * x).pow(0.3) * (1..5).sumOf { n -> sin(2 * PI * 160 * n * t) / n } / 1.2 }
    }

    /** Short noise that starts suddenly, such as a blanket that moves or, louder, a cough. */
    fun rustle(at: Double, seconds: Double, level: Double = 50.0) = apply {
        add(at, seconds, level) { _, x -> gaussian() * (1 - x).pow(1.5) }
    }

    /** A steady noise, such as a fan. */
    fun fan(from: Double, level: Double) = apply {
        for (i in (from * RATE).toInt() until sound.size) sound[i] += gaussian() * amplitude(level)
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

    private fun add(at: Double, seconds: Double, level: Double, wave: (t: Double, x: Double) -> Double) {
        val start = (at * RATE).toInt()
        val length = (seconds * RATE).toInt()
        for (i in 0 until length) {
            if (start + i < sound.size) sound[start + i] += amplitude(level) * wave(i.toDouble() / RATE, i.toDouble() / length)
        }
    }

    private fun gaussian(): Double = (1..12).sumOf { random.nextDouble() } - 6

    companion object {
        const val RATE = 16000

        /** Amplitude of a sound with this level, relative to full scale. */
        private fun amplitude(db: Double) = 10.0.pow((db - 112.35) / 20)
    }
}
