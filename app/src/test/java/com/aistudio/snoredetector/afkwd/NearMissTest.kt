package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SoundValues
import com.aistudio.snoredetector.afkwd.dsp.ThresholdTuner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NearMissTest {
    private val config = DetectionConfig()

    @Test
    fun suggestsJustEnoughToLetMarkedSnoresThroughAndKeepsOthersOut() {
        val suggestion = ThresholdTuner.suggest(
            current = config,
            snores = listOf(SoundValues(12f, 52f, 5), SoundValues(10f, 47f, 6), SoundValues(15f, 58f, 4)),
            others = listOf(SoundValues(14f, 41f, 5), SoundValues(20f, 38f, 1))
        )
        assertNotNull(suggestion)
        with(suggestion!!) {
            assertEquals(3, snoresFound)
            assertEquals(0, othersFound)
            assertEquals(config.copy(minLikeness = 45f), this.config)
        }
    }

    @Test
    fun easesTheRepetitionIfThatIsWhatIsMissing() {
        val suggestion = ThresholdTuner.suggest(config, List(3) { SoundValues(12f, 80f, 2) }, listOf(SoundValues(12f, 80f, 1)))
        assertNull("Single sounds say too little", ThresholdTuner.suggest(config, List(3) { SoundValues(12f, 80f, 1) }, emptyList()))
        assertEquals(config.copy(minSeries = 2), suggestion!!.config)
    }

    @Test
    fun suggestsNothingWhenMarksAreFewOrLooserSettingsOnlyAddFalseAlarms() {
        assertNull(ThresholdTuner.suggest(config, List(2) { SoundValues(12f, 50f, 5) }, emptyList()))
        assertNull(ThresholdTuner.suggest(config, List(3) { SoundValues(12f, 50f, 5) }, List(3) { SoundValues(12f, 52f, 5) }))
        assertNull("Too quiet can't be fixed", ThresholdTuner.suggest(config, List(3) { SoundValues(6.2f, 80f, 5) }, emptyList()))
    }
}
