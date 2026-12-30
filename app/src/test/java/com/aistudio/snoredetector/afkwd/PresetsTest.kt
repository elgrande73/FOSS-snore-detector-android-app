package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The presets have to be worth a choice. How they do on real recordings is in ARCHITECTURE.md. */
class PresetsTest {
    private val configs = DetectionPreset.entries.map { it.applyTo(DetectionConfig()) }

    /** The snores that each preset finds in the same night, from the most sensitive one on. */
    private fun find(samples: ShortArray): List<List<Sound>> = configs.map { config ->
        val monitor = SnoreMonitor(config, recordsEpisodes = false)
        val snores = ArrayList<Sound>()
        for (from in 0..samples.size - 1024 step 1024) {
            snores += monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L)
        }
        monitor.takeEpisodes(all = true)
        snores
    }

    private fun List<Sound>.between(from: Int, to: Int) = count { it.startMillis in from * 1000L..to * 1000L }

    @Test
    fun eachOneIsStricterThanTheOneBeforeInEveryWay() {
        for ((one, next) in configs.zipWithNext()) {
            assertTrue(next.minLoudness > one.minLoudness && next.minLikeness >= one.minLikeness + 5 && next.minSeries >= one.minSeries)
        }
        assertEquals("The one in the middle is the default", DetectionConfig(), configs[1])
        assertEquals(DetectionPreset.entries, configs.map { DetectionPreset.of(it) })
    }

    @Test
    fun theyFindDifferentParts() {
        // Quiet snoring from 10 s on, loud snoring from 130 s on, and talking from 240 s on
        val samples = TestSounds(330.0).snoring(10.0, 110.0, level = 36.5).snoring(130.0, 220.0, level = 56.0).speech(240.0, 320.0).samples()
        val (sensitive, balanced, loudOnly) = find(samples)
        assertTrue("Loud snoring is found by all of them", listOf(sensitive, balanced, loudOnly).all { it.between(125, 230) >= 20 })
        assertTrue("Quiet snoring: ${sensitive.between(0, 120)}, ${balanced.between(0, 120)}", sensitive.between(0, 120) >= 20 && balanced.between(0, 120) >= 20)
        assertEquals("and not by the one for loud snoring only", 0, loudOnly.between(0, 120))
        assertEquals("Talking is no snoring", listOf(0, 0), listOf(balanced, loudOnly).map { it.between(235, 330) })
    }
}
