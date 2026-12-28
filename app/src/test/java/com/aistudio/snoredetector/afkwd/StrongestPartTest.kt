package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import kotlin.math.pow
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Only the loudest part": a few seconds of each episode, and exactly the right ones. */
class StrongestPartTest {
    private class Part(val updates: List<EpisodeUpdate>) {
        val episode = updates.last().episode
        val piece = updates.last { it.audio != null }.audio!!
        val from = piece.startMillis
        val until = from + piece.samples.size / 16
        override fun toString() = "%.1f-%.1f s of %.1f-%.1f s".format(from / 1000.0, until / 1000.0, episode.startMillis / 1000.0, episode.startMillis / 1000.0 + episode.seconds)
    }

    private fun record(samples: ShortArray, seconds: Int): List<Part> {
        val monitor = SnoreMonitor(DetectionConfig(), seconds)
        val updates = ArrayList<EpisodeUpdate>()
        for (from in 0..samples.size - 1024 step 1024) {
            monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L)
            updates += monitor.takeEpisodes()
        }
        updates += monitor.takeEpisodes(all = true)
        val absorbed = updates.flatMap { it.absorbed }
        val parts = updates.filter { it.number !in absorbed }.groupBy { it.number }.values.map(::Part)
        for (part in parts) {
            val start = (part.from * 16).toInt()
            assertArrayEquals("$part: what was played", samples.copyOfRange(start, start + part.piece.samples.size), part.piece.samples)
            assertTrue("$part: not longer than $seconds s", part.piece.samples.size <= seconds * 16_000 + 16)
            assertTrue("The first one is new, the others take its place", part.updates.first().let { it.isNew && !it.replacesAudio } && part.updates.drop(1).all { it.replacesAudio })
        }
        return parts
    }

    /** How much snoring is between two moments. */
    private fun strength(snores: List<Sound>, from: Long, until: Long): Double =
        snores.sumOf { (minOf(it.endMillis, until) - maxOf(it.startMillis, from)).coerceAtLeast(0) * 10.0.pow(it.averageLevel / 10.0) }

    @Test
    fun theLoudestSecondsAreFoundWhereverTheyAre() {
        // An episode of five minutes with twenty louder seconds in it
        for (loud in listOf(10.0, 130.0, 285.0)) for (seconds in listOf(5, 15)) {
            val sounds = TestSounds(330.0)
            var at = 10.0
            while (at < 305) {
                sounds.snore(at, 1.4, if (at in loud - 0.1..loud + 20.0) 60.0 else 48.0)
                at += 4.0
            }
            val part = record(sounds.samples(), seconds).single()
            assertTrue("$seconds s from $loud s on: $part", part.from / 1000.0 > loud - 1.5 && part.until / 1000.0 < loud + 24)
            assertEquals("$part", seconds.toDouble(), (part.until - part.from) / 1000.0, 1.0)
            assertTrue("It begins right before a snore: $part", part.episode.snores.any { it.startMillis - part.from in 400..600 })
        }
    }

    @Test
    fun aShortEpisodeIsRecordedAsAWhole() {
        val part = record(TestSounds(60.0).snoring(10.0, 30.0).samples(), seconds = 60).single()
        assertTrue("$part", part.from <= part.episode.startMillis - 400)
        assertTrue("$part", part.until >= part.episode.snores.last().endMillis + 900)
    }

    @Test
    fun everyEpisodeHasItsOwn() {
        val parts = record(TestSounds(260.0).snoring(10.0, 60.0).snoring(110.0, 150.0, level = 55.0).snoring(200.0, 240.0).samples(), seconds = 10)
        assertEquals(3, parts.size)
        for (part in parts) assertTrue("$part", part.from >= part.episode.startMillis - 600 && part.until <= part.episode.snores.last().endMillis + 1_100)
    }

    @Test
    fun inRandomNightsNoStrongerPartIsMissed() {
        (1..16).toList().parallelStream().forEach { seed ->
            val random = Random(seed)
            val sounds = TestSounds(420.0, seed = seed)
            var at = 8.0
            var level = 50.0
            while (at < 400) {
                level = (level + random.nextDouble(-4.0, 4.0)).coerceIn(46.0, 62.0)
                sounds.snore(at, 1.0 + random.nextDouble(), level)
                at += 3.5 + random.nextDouble() + if (random.nextInt(25) == 0) random.nextDouble(10.0, 60.0) else 0.0
            }
            val seconds = listOf(5, 10, 20, 30, 60)[seed % 5]
            for (part in record(sounds.samples(), seconds)) {
                val snores = part.episode.snores
                val best = snores.maxOf { strength(snores, it.startMillis - 500, it.startMillis - 500 + seconds * 1000L) }
                assertTrue("$seed, $seconds s: $part has ${strength(snores, part.from, part.until) / best} of the strongest", strength(snores, part.from, part.until) > 0.95 * best)
            }
        }
    }
}
