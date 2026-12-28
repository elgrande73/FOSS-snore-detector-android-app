package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SetupCheckAccumulator
import com.aistudio.snoredetector.afkwd.dsp.SetupCheckReport
import com.aistudio.snoredetector.afkwd.dsp.SetupVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupCheckAccumulatorTest {
    private fun check(
        samples: ShortArray,
        config: DetectionConfig = DetectionConfig(),
        mediaPlaying: Boolean = false,
        inspect: (SetupCheckAccumulator) -> Unit = {}
    ): SetupCheckReport {
        val accumulator = SetupCheckAccumulator(config)
        val buffer = ShortArray(1024)
        for (from in 0..samples.size - 1024 step 1024) {
            samples.copyInto(buffer, 0, from, from + 1024)
            accumulator.add(buffer, 1024, mediaPlaying)
        }
        inspect(accumulator)
        return accumulator.report()
    }

    private fun SetupCheckReport.row(criterion: Criterion) = criteria.single { it.criterion == criterion }

    private val snoring = TestSounds(40.0).snoring(11.0, 32.0, period = 3.0).samples()

    @Test
    fun imitatedSnoresAreDetected() {
        val report = check(snoring) {
            assertEquals(40f, it.elapsedSeconds, 0.1f)
            assertTrue("${it.soundsHeard}", it.soundsHeard in 6..8)
        }
        assertEquals(SetupVerdict.DETECTED, report.verdict)
        assertTrue(report.criteria.toString(), report.criteria.all { it.isMet })
        assertEquals(30f, report.roomDb, 2f)
        assertNull(report.suggestion)
    }

    @Test
    fun aQuietRoomHasNoTestSound() {
        val report = check(TestSounds(40.0).samples())
        assertEquals(SetupVerdict.NO_TEST_SOUND, report.verdict)
        assertTrue(report.criteria.isEmpty())
        assertEquals(30f, report.roomDb, 2f)
    }

    @Test
    fun aMutedMicrophoneIsReported() {
        assertEquals(SetupVerdict.NO_SIGNAL, check(ShortArray(16000 * 40)).verdict)
        assertEquals(SetupVerdict.NO_SIGNAL, SetupCheckAccumulator(DetectionConfig()).report().verdict)
    }

    @Test
    fun speechExplainsWhatIsWrongAndSuggestsNothing() {
        val report = check(TestSounds(40.0).speech(11.0, 38.0).samples())
        assertEquals(SetupVerdict.NOT_DETECTED, report.verdict)
        assertFalse(report.row(Criterion.LIKENESS).isMet)
        assertTrue("${report.rejection}", report.rejection in listOf(Rejection.UNSTEADY, Rejection.VOICE, Rejection.LENGTH))
        assertNull(report.suggestion)
    }

    @Test
    fun aSingleMissingCriterionComesWithASuggestion() {
        val strict = DetectionConfig(minRepeats = 8)
        val report = check(snoring, strict)
        assertEquals(SetupVerdict.NOT_DETECTED, report.verdict)
        assertEquals(Rejection.NOT_REPEATED, report.rejection)
        val suggestion = report.suggestion!!
        assertEquals(strict.copy(minRepeats = suggestion.minRepeats), suggestion)
        assertEquals(SetupVerdict.DETECTED, check(snoring, suggestion).verdict)

        val loud = DetectionConfig(minLoudness = 24f)
        val quietSnores = TestSounds(40.0).snoring(11.0, 32.0, period = 3.0, level = 40.0).samples()
        assertEquals(SetupVerdict.DETECTED, check(quietSnores, check(quietSnores, loud).suggestion!!).verdict)
    }

    @Test
    fun mediaPlaybackPausesDetectionLikeDuringMonitoring() {
        val report = check(snoring, mediaPlaying = true)
        assertTrue(report.pausedForMedia)
        assertEquals(SetupVerdict.NO_TEST_SOUND, report.verdict)
        val ignored = check(snoring, DetectionConfig(ignoreDuringMediaPlayback = false), mediaPlaying = true)
        assertFalse(ignored.pausedForMedia)
        assertEquals(SetupVerdict.DETECTED, ignored.verdict)
    }
}
