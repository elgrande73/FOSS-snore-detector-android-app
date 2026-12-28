package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Whoever listens to an episode must hear all of it, whatever interrupts the snoring and wherever.
 * Nights are written as text: "3s" are three snores, "12t" twelve seconds of talking, "h" is humming,
 * "m" movement, "c" coughing, "f" a fan that starts and "q" quiet.
 */
class EpisodeRecordingTest {
    /** @property snores when each snore was played, in seconds */
    private class Scene(val samples: ShortArray, val snores: List<Double>)

    private class Recording(updates: List<EpisodeUpdate>) {
        val episode = updates.last().episode
        val pieces = updates.mapNotNull { it.audio }
        val samples = pieces.flatMap { it.samples.toList() }

        /** Positions in what was played. */
        val end = pieces.last().end
        val start = end - samples.size
        fun has(second: Double, seconds: Double = 0.0) = second * RATE >= start && (second + seconds) * RATE <= end
        override fun toString() = "%.1f-%.1f s".format(start / RATE, end / RATE)
    }

    private fun scene(text: String, seed: Int = 1): Scene {
        val parts = text.split(" ").map { it.last() to it.dropLast(1).toDouble() }
        val random = Random(seed)
        val length = 8 + parts.sumOf { (kind, amount) -> if (kind == 's') amount * 4.2 else amount }
        val sounds = TestSounds(length + 4, seed = seed)
        val snores = ArrayList<Double>()
        var at = 6.0
        for ((kind, amount) in parts) {
            when (kind) {
                's' -> repeat(amount.toInt()) {
                    snores += at
                    sounds.snore(at, 1.2 + random.nextDouble() * 0.3, 48 + random.nextDouble() * 5)
                    at += 3.6 + random.nextDouble() * 0.6
                }
                't' -> sounds.speech(at, at + amount)
                'h' -> for (n in 0 until (amount / 2.5).toInt()) sounds.hum(at + n * 2.5, 0.6 + random.nextDouble() * 1.4)
                'm' -> for (n in 0 until (amount / 1.5).toInt()) sounds.rustle(at + n * 1.5, 0.2 + random.nextDouble())
                'c' -> for (n in 0 until (amount / 1.2).toInt()) sounds.rustle(at + n * 1.2, 0.3, level = 62.0)
                'f' -> sounds.fan(at, 36.0)
            }
            if (kind != 's') at += amount
        }
        return Scene(sounds.samples(), snores)
    }

    private fun record(scene: Scene, config: DetectionConfig = DetectionConfig(), isPaused: (Double) -> Boolean = { false }): Pair<List<Recording>, List<Sound>> {
        val monitor = SnoreMonitor(config)
        val updates = ArrayList<EpisodeUpdate>()
        val sounds = ArrayList<Sound>()
        val buffer = ShortArray(1024)
        for (from in 0..scene.samples.size - 1024 step 1024) {
            scene.samples.copyInto(buffer, 0, from, from + 1024)
            monitor.process(buffer, 1024, (from + 1024) / 16L, isPaused(from / RATE))
            sounds += monitor.takeSettled()
            updates += monitor.takeEpisodes()
        }
        updates += monitor.takeEpisodes(all = true)
        sounds += monitor.takeSettled()
        val absorbed = updates.flatMap { it.absorbed }
        return updates.filter { it.number !in absorbed }.groupBy { it.number }.values.map(::Recording) to sounds
    }

    /** What has to be true for every night. */
    private fun check(name: String, scene: Scene, recordings: List<Recording>, sounds: List<Sound>, config: DetectionConfig = DetectionConfig()) {
        val played = scene.samples
        for (recording in recordings) {
            // Without gaps and exactly as it was
            recording.pieces.zipWithNext { a, b -> assertEquals("$name: a gap in the recording", a.end, b.end - b.samples.size) }
            assertTrue("$name: other sound than was played", recording.samples.indices.all { recording.samples[it] == played[recording.start.toInt() + it] })
            assertEquals("$name: the start", recording.start / 16.0, recording.pieces.first().startMillis.toDouble(), 1.0)
            for (snore in recording.episode.snores) {
                assertTrue("$name: a snore at ${snore.startMillis} ms is not in $recording", recording.has(snore.startMillis / 1000.0, snore.seconds.toDouble()))
            }
        }
        recordings.sortedBy { it.start }.zipWithNext { a, b -> assertTrue("$name: $a and $b overlap", a.end <= b.start) }
        // Also what was loud and like a snore but did not count, if it is less than half a minute away
        val likely = sounds.filter { it.loudness >= config.minLoudness && it.likeness >= config.minLikeness }.sortedBy { it.startMillis }
        val groups = ArrayList<MutableList<Sound>>()
        for (sound in likely) {
            val last = groups.lastOrNull()?.maxOf { it.endMillis }
            if (last == null || sound.startMillis - last >= 30_000) groups += mutableListOf(sound) else groups.last() += sound
        }
        for (group in groups.filter { group -> group.any { it.isSnore } }) {
            val first = group.indexOfFirst { it.isSnore }
            val last = group.indexOfLast { it.isSnore }
            for ((index, sound) in group.withIndex()) {
                // An episode is closed after a while, and it is not known before how long a series becomes
                if (group[first].startMillis - sound.startMillis > 60_000 || sound.endMillis - group[last].endMillis > 55_000) continue
                assertTrue(
                    "$name: sound ${index + 1} of ${group.size} at ${sound.startMillis} ms is in none of $recordings",
                    recordings.any { it.has(sound.startMillis / 1000.0, sound.seconds.toDouble()) }
                )
            }
        }
    }

    /** Every snore that was played can be heard, also those that did not count. */
    private fun check(text: String, episodes: Int = 1, isPaused: (Double) -> Boolean = { false }) {
        for (seed in 1..2) {
            val scene = scene(text, seed)
            val (recordings, sounds) = record(scene, isPaused = isPaused)
            val name = "$text ($recordings)"
            check(name, scene, recordings, sounds)
            assertEquals(name, episodes, recordings.size)
            val missing = scene.snores.filter { snore -> recordings.none { it.has(snore, 1.2) } }
            assertTrue("$name: missing are the snores at $missing", missing.isEmpty())
        }
    }

    @Test
    fun talkingBetweenSnoresLeavesNothingOut() {
        for (night in listOf("4s 5t 4s", "4s 10t 4s", "5s 20t 5s", "3s 21t 6s", "3s 8t 3s 8t 3s", "6s 12t 4s 12t 4s 6t 5s")) check(night)
    }

    @Test
    fun snoresThatWereTooFewToCountAreInItToo() {
        // Three in a row count. The others are close enough to belong to them
        for (night in listOf("2s 10t 4s", "1s 15t 4s", "4s 10t 2s", "4s 15t 2s", "2s 8t 4s 8t 2s", "1s 25q 1s 25q 1s 25q 4s", "4s 14q 1s 14q 1s")) check(night)
    }

    @Test
    fun anyInterruptionLeavesNothingOut() {
        for (night in listOf("4s 12h 4s", "4s 12m 4s", "4s 6c 4s", "4s 20q 4s", "3s 6t 6m 6c 4s", "2s 5c 4s 9h 2s", "5s 25m 3s 10q 3s")) check(night)
    }

    @Test
    fun soundsBeforeAndAfterDontCutAnything() {
        // The first snore after talking is one sound with the end of it, and still has to be heard
        for (night in listOf("10t 5s", "5s 10t", "8m 4s 8m", "6c 4s 10t 4s 6c", "15t 5s 15t")) check(night)
    }

    @Test
    fun aLongInterruptionStartsAnotherEpisodeAndLosesNothing() {
        for (night in listOf("4s 45q 4s", "4s 45t 5s", "5s 50t 5s", "2s 8t 4s 45q 4s 8t 2s")) check(night, episodes = 2)
    }

    @Test
    fun aRecordingGoesOnWhileMediaPlays() {
        // The snores at 26 and 30 s are covered by music and don't count, but they are part of what happened
        check("10s") { it in 24.0..32.0 }
        check("4s 10t 4s") { it in 24.0..30.0 }
    }

    @Test
    fun aRecordingIsCompleteWhereverMonitoringStartsAndStops() {
        val scene = scene("4s 8t 4s")
        for (from in listOf(5.0, 6.3, 7.0)) for (until in listOf(41.0, 43.5, 45.0)) {
            val part = Scene(scene.samples.copyOfRange((from * RATE).toInt(), (until * RATE).toInt()), scene.snores.map { it - from }.filter { it >= 0 && it + 1.6 < until - from })
            val (recordings, sounds) = record(part)
            check("from $from to $until s", part, recordings, sounds)
            assertTrue("from $from to $until s: $recordings", part.snores.drop(1).all { snore -> recordings.any { it.has(snore, 1.2) } })
        }
    }

    @Test
    fun otherSettingsLeaveNothingOutEither() {
        for (series in listOf(1, 2, 5, 6)) for (night in listOf("7s 12t 7s", "2s 8t 7s 10c 3s", "7s 25q 1s 8t 7s")) {
            val config = DetectionConfig(minSeries = series)
            val scene = scene(night)
            val (recordings, sounds) = record(scene, config)
            check("$night with a series of $series ($recordings)", scene, recordings, sounds, config)
            val missing = scene.snores.filter { snore -> recordings.none { it.has(snore, 1.2) } }
            assertTrue("$night with a series of $series ($recordings): missing are $missing", missing.isEmpty())
        }
    }

    @Test
    fun episodesThatGrowTogetherBecomeOne() {
        // The similar sounds before and after are too quiet to count, so at first the single snore at 78 s stands alone
        val monitor = SnoreMonitor(DetectionConfig(minSeries = 6))
        val updates = ArrayList<EpisodeUpdate>()
        val sounds = TestSounds(200.0).snoring(6.0, 30.0)
        for (n in 0..9) sounds.snore(50.0 + 3 * n)
        val samples = sounds.samples()
        for (from in 0..samples.size - 1024 step 1024) {
            monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L)
            updates += monitor.takeEpisodes()
        }
        updates += monitor.takeEpisodes(all = true)
        val absorbed = updates.flatMap { it.absorbed }
        assertEquals("One entry is left", 1, updates.map { it.number }.distinct().count { it !in absorbed })
    }

    @Test
    fun randomNightsAreComplete() {
        val nights = (1..24).toList().parallelStream().map { seed ->
            val random = Random(seed)
            val parts = List(random.nextInt(2, 6)) { "${random.nextInt(1, 8)}s ${random.nextInt(2, 40)}${"tttqqhmcf".random(random)}" }
            val text = parts.joinToString(" ")
            val scene = scene(text, seed)
            val media = random.nextInt(10, 60).let { if (seed % 5 == 0) it..it + 20 else IntRange.EMPTY }
            val (recordings, sounds) = record(scene) { it.toInt() in media }
            check("$seed: $text ($recordings)", scene, recordings, sounds)
            recordings.size
        }.toList()
        assertTrue("$nights", nights.sum() >= 24)
    }
}

private const val RATE = 16000.0
