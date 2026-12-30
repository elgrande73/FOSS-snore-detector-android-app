package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.HeardSound
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.breaks
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an episode is, as CONCEPT.md says it. */
class EpisodesTest {
    private data class Heard(override val startMillis: Long, override val likeness: Float, override val series: Int, override val loudness: Float = 20f) : HeardSound {
        override val endMillis get() = startMillis + 1_000
    }

    private val config = DetectionConfig()

    /** Sounds that are like a snore at these seconds. With a "!" they are repeated often enough, with a "-" they are like something else. */
    private fun night(text: String) = text.split(" ").map {
        Heard(it.filter(Char::isDigit).toLong() * 1000, likeness = if ("-" in it) 30f else 80f, series = if ("!" in it) 3 else 1)
    }

    /** For example "10-31: 5", from the first to the last snore and how many. */
    private fun episodes(text: String) = night(text).findEpisodes(config).map { "${it.first().startMillis / 1000}-${it.last().endMillis / 1000}: ${it.size}" }

    @Test
    fun enoughSimilarSoundsMakeAnEpisodeWithWhateverIsLikeASnoreAroundThem() {
        assertEquals("Too few in a row", emptyList<String>(), episodes("10 14 18 22"))
        assertEquals(listOf("10-19: 3"), episodes("10! 14! 18!"))
        assertEquals("Each within ten seconds of the next one", listOf("0-46: 7"), episodes("0 9 18! 22! 26! 36 45"))
        assertEquals("Eleven seconds are too long", listOf("18-27: 3"), episodes("7 18! 22! 26! 37"))
        assertEquals("What is not like a snore does not lead further", listOf("18-27: 3"), episodes("5 12- 18! 20- 22! 26! 31- 39"))
    }

    @Test
    fun aPauseOfHalfAMinuteEndsAnEpisode() {
        assertEquals("One, with the single sound in between", listOf("0-46: 7"), episodes("0! 4! 8! 22 37! 41! 45!"))
        assertEquals(listOf("0-9: 3", "39-48: 3"), episodes("0! 4! 8! 24 39! 43! 47!"))
        assertEquals("The sounds around them shorten the pause", listOf("0-55: 8"), episodes("0! 4! 8! 17 46! 50! 54! 45"
            .split(" ").sortedBy { it.trimEnd('!').toInt() }.joinToString(" ")))
    }

    @Test
    fun anEpisodeDoesNotBeginLongBeforeItsRepetition() {
        val restless = (0..150 step 5).joinToString(" ")
        assertEquals("80 seconds at most", listOf("75-164: 19"), episodes("$restless 155! 159! 163!"))
        assertEquals("But it can go on for any time", listOf("0-159: 34"), episodes("0! 4! 8! " + (9..154 step 5).joinToString(" ") + " 158"))
    }

    @Test
    fun theUserChoosesWhenAnEpisodeIsOver() {
        // Without a snore for 12, 25 and 51 seconds
        val night = night("0! 4! 8! 21! 25! 29! 55! 59! 63! 115! 119! 123!")
        fun starts(maxBreak: Int) = night.findEpisodes(config.copy(maxBreak = maxBreak)).map { it.first().startMillis / 1000 }
        assertEquals(listOf(0L, 21L, 55L, 115L), starts(10))
        assertEquals(listOf(0L, 55L, 115L), starts(20))
        assertEquals(listOf(0L, 115L), starts(30))
        assertEquals(listOf(0L), starts(60))
        assertEquals("The analysis shows all of them", listOf(9L..21L, 30L..55L, 64L..115L), night.breaks().map { it.first / 1000..it.last / 1000 })
        assertEquals("Two breaths are no break", emptyList<LongRange>(), night("0! 4! 13! 22!").breaks())
    }

    private fun randomNight(random: Random, sounds: Int): List<Heard> {
        var time = 0L
        return List(sounds) {
            // In tenths of a second, as the rule counts them
            time += random.nextLong(15, if (random.nextInt(6) == 0) 450 else 90) * 100
            Heard(time, random.nextInt(20, 100).toFloat(), if (random.nextInt(4) == 0) random.nextInt(2, 8) else 1, random.nextInt(6, 25).toFloat())
        }
    }

    @Test
    fun everyNightKeepsTheRules() {
        for (seed in 1..300) {
            val random = Random(seed)
            val night = randomNight(random, 120)
            val config = DetectionConfig(random.nextInt(6, 14).toFloat(), random.nextInt(30, 70).toFloat(), random.nextInt(1, 6), DetectionSettings.BREAKS.random(random))
            val episodes = night.findEpisodes(config)
            val name = "seed $seed, $config"
            for (snores in episodes) {
                assertTrue(name, snores.all { it.isLikeSnore(config) })
                assertTrue("$name: one of them is repeated", snores.any { it.series >= config.minSeries })
                assertEquals("$name: nothing in between is left out", night.filter { it.isLikeSnore(config) && it.startMillis in snores.first().startMillis..snores.last().startMillis }, snores)
                assertTrue("$name: no long pause", snores.zipWithNext { a, b -> b.startMillis - a.endMillis }.all { it < config.maxBreak * 1000L })
            }
            episodes.zipWithNext { a, b -> assertTrue("$name: a pause between two of them", b.first().startMillis - a.last().endMillis >= config.maxBreak * 1000L) }
            assertTrue("$name: every repeated one counts", episodes.flatten().containsAll(night.filter { it.isLikeSnore(config) && it.series >= config.minSeries }))
            // Whoever makes a setting stricter never gets more
            for (stricter in listOf(config.copy(minLoudness = config.minLoudness + 3), config.copy(minLikeness = config.minLikeness + 10), config.copy(minSeries = config.minSeries + 1))) {
                assertTrue("$name: $stricter", episodes.flatten().containsAll(night.findEpisodes(stricter).flatten()))
            }
        }
    }

    /** The monitor hears a night bit by bit, and must come to the same result as somebody who has all of it. */
    @Test
    fun aRunningNightHasTheSameEpisodesAsAnOldOne() {
        var found = 0
        for (seed in 1..12) {
            val random = Random(seed)
            val sounds = TestSounds(200.0, seed = seed)
            var at = 6.0
            while (at < 190) {
                when (random.nextInt(8)) {
                    0 -> sounds.speech(at, at + 2 + random.nextDouble() * 4)
                    1 -> sounds.rustle(at, 0.5)
                    else -> sounds.snore(at, 0.8 + random.nextDouble() * 1.4, 40 + random.nextDouble() * 16)
                }
                at += if (random.nextInt(9) == 0) random.nextDouble(12.0, 45.0) else random.nextDouble(3.0, 9.0)
            }
            val config = DetectionConfig(minSeries = random.nextInt(1, 5), maxBreak = DetectionSettings.BREAKS[seed % 4])
            val monitor = SnoreMonitor(config)
            val heard = ArrayList<Sound>()
            val updates = ArrayList<EpisodeUpdate>()
            val snores = ArrayList<Sound>()
            val samples = sounds.samples()
            for (from in 0..samples.size - 1024 step 1024) {
                snores += monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L)
                heard += monitor.takeSounds()
                updates += monitor.takeEpisodes()
            }
            updates += monitor.takeEpisodes(all = true)
            val absorbed = updates.flatMap { it.absorbed }
            val live = updates.filter { it.number !in absorbed }.groupBy { it.number }.values.map { it.last().episode.snores }.sortedBy { it.first().startMillis }
            val afterwards = heard.findEpisodes(config)
            assertEquals("seed $seed, $config", afterwards.map { snoring -> snoring.map { it.startMillis } }, live.map { snoring -> snoring.map { it.startMillis } })
            assertEquals("seed $seed: every snore was counted once", afterwards.flatten().toSet(), snores.toSet())
            assertEquals(snores.size, snores.toSet().size)
            assertEquals("seed $seed", afterwards.flatten().toSet(), heard.filter { it.isSnore }.toSet())
            found += afterwards.size
        }
        assertTrue("$found episodes", found > 20)
    }
}
