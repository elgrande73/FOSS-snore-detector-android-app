package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recording of an episode is exactly the episode: from a second before its first snore to a second
 * after its last one, without a gap, whatever interrupts it.
 *
 * Nights are written as text: "3s" are three snores, "12t" twelve seconds of talking, "h" is humming,
 * "m" movement, "c" coughing and "q" quiet.
 */
class EpisodeRecordingTest {
    private fun night(text: String, seed: Int = 1): ShortArray {
        val parts = text.split(" ").map { it.last() to it.dropLast(1).toDouble() }
        val random = Random(seed)
        val sounds = TestSounds(12 + parts.sumOf { (kind, amount) -> if (kind == 's') amount * 4.2 else amount }, seed = seed)
        var at = 6.0
        for ((kind, amount) in parts) {
            when (kind) {
                's' -> repeat(amount.toInt()) {
                    sounds.snore(at, 1.2 + random.nextDouble() * 0.3, 48 + random.nextDouble() * 5)
                    at += 3.6 + random.nextDouble() * 0.6
                }
                't' -> sounds.speech(at, at + amount)
                'h' -> for (n in 0 until (amount / 2.5).toInt()) sounds.hum(at + n * 2.5, 0.6 + random.nextDouble() * 1.4)
                'm' -> for (n in 0 until (amount / 1.5).toInt()) sounds.rustle(at + n * 1.5, 0.2 + random.nextDouble())
                'c' -> for (n in 0 until (amount / 1.2).toInt()) sounds.rustle(at + n * 1.2, 0.3, level = 62.0)
            }
            if (kind != 's') at += amount
        }
        return sounds.samples()
    }

    /** Checks every episode of a night. @return how many there are */
    private fun check(name: String, samples: ShortArray, config: DetectionConfig = DetectionConfig(), isPaused: (Double) -> Boolean = { false }): Int {
        val monitor = SnoreMonitor(config)
        val updates = ArrayList<EpisodeUpdate>()
        for (from in 0..samples.size - 1024 step 1024) {
            monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L, isPaused(from / 16_000.0))
            updates += monitor.takeEpisodes()
        }
        updates += monitor.takeEpisodes(all = true)
        val absorbed = updates.flatMap { it.absorbed }
        val episodes = updates.filter { it.number !in absorbed }.groupBy { it.number }.values
        val heard = samples.size / 1024 * 64L
        for (episode in episodes) {
            val pieces = episode.mapNotNull { it.audio }
            pieces.zipWithNext { a, b -> assertEquals("$name: a gap in the recording", a.end, b.end - b.samples.size) }
            val start = (pieces.first().end - pieces.first().samples.size).toInt()
            for (piece in pieces) assertArrayEquals("$name: what was played", samples.copyOfRange((piece.end - piece.samples.size).toInt(), piece.end.toInt()), piece.samples)
            val last = episode.last().episode
            assertEquals("$name: the start", maxOf(0L, last.startMillis - 1_000).toDouble(), start / 16.0, 1.0)
            assertEquals("$name: the end", minOf(heard, last.snores.last().endMillis + 1_000).toDouble(), pieces.last().end / 16.0, 1.0)
        }
        return episodes.size
    }

    @Test
    fun whateverInterruptsAnEpisodeIsInIt() {
        for (night in listOf("4s 10t 4s", "3s 21t 6s", "6s 12t 4s 12t 4s 6t 5s", "4s 12h 4s", "4s 6c 4s", "4s 20q 4s", "5s 20m 3s 10q 3s", "10t 5s", "5s 10t")) {
            assertEquals(night, 1, check(night, night(night)))
        }
        for (night in listOf("4s 45q 4s", "5s 50t 5s")) assertEquals(night, 2, check(night, night(night)))
        assertEquals("Music covers the snores at 26 and 30 s", 1, check("10s", night("10s")) { it in 24.0..32.0 })
    }

    @Test
    fun aRecordingIsCompleteWhereverMonitoringStartsAndStops() {
        val samples = night("4s 8t 4s")
        for (from in listOf(5.0, 6.3, 7.0)) for (until in listOf(41.0, 43.5, 45.0)) {
            check("from $from to $until s", samples.copyOfRange((from * 16_000).toInt(), (until * 16_000).toInt()))
        }
    }

    @Test
    fun episodesThatGrowTogetherBecomeOne() {
        // At first there are too few in the middle
        val sounds = TestSounds(130.0).snoring(6.0, 30.0)
        for (n in 0..9) sounds.snore(50.0 + 3 * n)
        for (series in listOf(1, 3, 6)) assertEquals("$series in a row", 1, check("$series in a row", sounds.samples(), DetectionConfig(minSeries = series)))
    }

    @Test
    fun randomNightsAreRecordedWithoutAGap() {
        val episodes = (1..10).sumOf { seed ->
            val random = Random(seed)
            val text = List(random.nextInt(2, 6)) { "${random.nextInt(1, 8)}s ${random.nextInt(2, 40)}${"ttqqhmc".random(random)}" }.joinToString(" ")
            check("$seed: $text", night(text, seed), DetectionConfig(minSeries = random.nextInt(1, 5)))
        }
        assertTrue("$episodes", episodes >= 10)
    }
}
