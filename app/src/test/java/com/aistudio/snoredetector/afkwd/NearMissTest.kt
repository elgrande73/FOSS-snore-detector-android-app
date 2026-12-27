package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.AnalysisResult
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.NearMissCandidate
import com.aistudio.snoredetector.afkwd.dsp.NearMissTracker
import com.aistudio.snoredetector.afkwd.dsp.SoundFeatures
import com.aistudio.snoredetector.afkwd.dsp.ThresholdTuner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NearMissTest {
    private enum class Sound { QUIET, LOUD, SNORE }

    private val tracker = NearMissTracker()
    private var now = 1_000_000L

    private fun play(sound: Sound, seconds: Double, zcr: Float = 0.3f): List<NearMissCandidate> {
        val found = mutableListOf<NearMissCandidate>()
        repeat((seconds * 1000 / FRAME_MS).toInt()) {
            now += FRAME_MS
            val loud = sound != Sound.QUIET
            val result = AnalysisResult(
                rms = 0f, db = if (loud) 70f else 30f, zcr = zcr, bandEnergy = 0.02f, lowFreqEnergyRatio = 0.7f,
                rmsThresholdMet = loud, zcrThresholdMet = sound == Sound.SNORE, bandThresholdMet = loud,
                lowFreqThresholdMet = loud, isSnoring = sound == Sound.SNORE
            )
            tracker.onFrame(now, ShortArray(4), result, 1.0f)?.let { found += it }
        }
        return found
    }

    @Test
    fun aLoudRejectedSoundIsReportedOnceItHasEnded() {
        assertTrue(play(Sound.LOUD, 3.0, zcr = 0.25f).isEmpty())
        val candidate = play(Sound.QUIET, 4.0).single()

        assertEquals(3.0, candidate.durationSeconds, 0.15)
        assertEquals(0.25f, candidate.features.zcr, 0.001f)
        assertEquals(70f, candidate.features.db, 0.001f)
        assertTrue(candidate.frames.isNotEmpty())
    }

    @Test
    fun loggedSnoresShortSoundsAndQuietAreNotNearMisses() {
        play(Sound.SNORE, 2.0)
        assertTrue(play(Sound.QUIET, 4.0).isEmpty())
        play(Sound.LOUD, 0.5)
        assertTrue(play(Sound.QUIET, 4.0).isEmpty())
    }

    @Test
    fun aFewSnoreLikeFramesThatTheDetectorIgnoredStillCountAsANearMiss() {
        play(Sound.LOUD, 2.0)
        play(Sound.SNORE, 0.3)
        play(Sound.LOUD, 2.0)
        assertEquals(1, play(Sound.QUIET, 4.0).size)
    }

    @Test
    fun aSnoreInterruptedByShortGapsCountsAsLogged() {
        repeat(4) {
            play(Sound.SNORE, 0.4)
            play(Sound.LOUD, 0.6)
        }
        assertTrue(play(Sound.QUIET, 4.0).isEmpty())
    }

    @Test
    fun aNoiseThatNeverStopsIsReportedOnce() {
        val candidate = play(Sound.LOUD, 300.0).single()
        assertTrue("Clip is capped at about 12 s", candidate.frames.size <= 187)
        assertTrue(play(Sound.QUIET, 4.0).isEmpty())
        play(Sound.LOUD, 3.0)
        assertEquals("Listens again after quiet", 1, play(Sound.QUIET, 4.0).size)
    }

    @Test
    fun resetDropsTheSoundInProgress() {
        play(Sound.LOUD, 3.0)
        tracker.reset()
        assertTrue(play(Sound.QUIET, 4.0).isEmpty())
    }

    private fun sound(zcr: Float, low: Float = 0.8f, band: Float = 0.03f) = SoundFeatures(70f, zcr, band, low)

    @Test
    fun suggestsJustEnoughToLetMarkedSnoresThroughAndKeepsOthersOut() {
        val config = DetectionConfig()
        val suggestion = ThresholdTuner.suggest(
            current = config,
            markedSnores = listOf(sound(0.17f), sound(0.18f), sound(0.19f)),
            loggedSnores = listOf(sound(0.10f)),
            others = listOf(sound(0.28f), sound(0.30f))
        )

        assertNotNull(suggestion)
        with(suggestion!!) {
            assertEquals(1, snoresCaughtBefore)
            assertEquals(4, snoresCaughtAfter)
            assertEquals(2, otherSoundsRejectedAfter)
            assertTrue(this.config.zcrThreshold in 0.19f..0.21f)
            assertEquals("Criteria that were met stay as they are", config.lowFreqRatioThreshold, this.config.lowFreqRatioThreshold)
            assertEquals(config.rmsDbThreshold, this.config.rmsDbThreshold)
        }
    }

    @Test
    fun suggestsNothingWhenMarksAreFewOrLooserSettingsOnlyAddFalseAlarms() {
        val config = DetectionConfig()
        assertNull(ThresholdTuner.suggest(config, List(2) { sound(0.2f) }, emptyList(), emptyList()))
        assertNull(ThresholdTuner.suggest(config, List(3) { sound(0.2f) }, emptyList(), List(3) { sound(0.19f) }))
        assertNull("Switched-off criteria are left alone",
            ThresholdTuner.suggest(config.copy(useZcr = false), List(3) { sound(0.2f) }, emptyList(), emptyList()))
    }

    private companion object {
        const val FRAME_MS = 64L
    }
}
