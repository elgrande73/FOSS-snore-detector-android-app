package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Ear
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SetupCheckAccumulator
import com.aistudio.snoredetector.afkwd.dsp.SetupCheckReport
import com.aistudio.snoredetector.afkwd.dsp.SetupVerdict
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupCheckAccumulatorTest {
    private fun check(
        samples: ShortArray,
        config: DetectionConfig = DetectionConfig(),
        inspect: (SetupCheckAccumulator) -> Unit = {}
    ): SetupCheckReport {
        val accumulator = SetupCheckAccumulator(config.minLoudness)
        val buffer = ShortArray(1024)
        for (from in 0..samples.size - 1024 step 1024) {
            samples.copyInto(buffer, 0, from, from + 1024)
            accumulator.add(buffer, 1024)
        }
        inspect(accumulator)
        return accumulator.finish().report(config)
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

    /** The test judges as the night will, and its result can be compared with the others. */
    @Test
    fun whoeverIsChosenJudgesTheTest() {
        var number = 0
        val ear = Ear { FutureTask { Hearing(if (number++ % 2 == 0) 20 else 30, SoundWord.MOVEMENT) }.also { it.run() } }
        val accumulator = SetupCheckAccumulator(7f, ear = ear)
        val buffer = ShortArray(1024)
        for (from in 0..snoring.size - 1024 step 1024) accumulator.add(snoring.copyInto(buffer, 0, from, from + 1024), 1024)
        val check = accumulator.finish()
        assertEquals(SetupVerdict.DETECTED, check.report(DetectionConfig()).verdict)
        val report = check.report(DetectionConfig(listener = Listener.TRAINED_EAR))
        assertEquals(SetupVerdict.NOT_DETECTED, report.verdict)
        assertTrue("${report.row(Criterion.LIKENESS)}", report.row(Criterion.LIKENESS).measured in 20f..30f)
        assertEquals(Rejection.UNLIKE_SNORE, report.rejection)
        assertEquals("And back", SetupVerdict.DETECTED, check.report(DetectionConfig()).verdict)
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
        assertEquals(SetupVerdict.NO_SIGNAL, SetupCheckAccumulator(7f).finish().report(DetectionConfig()).verdict)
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
        val strict = DetectionConfig(minSeries = 9)
        val report = check(snoring, strict)
        assertEquals(SetupVerdict.NOT_DETECTED, report.verdict)
        assertEquals(Rejection.NOT_REPEATED, report.rejection)
        val suggestion = report.suggestion!!
        assertEquals(strict.copy(minSeries = suggestion.minSeries), suggestion)
        assertEquals(SetupVerdict.DETECTED, check(snoring, suggestion).verdict)

        val loud = DetectionConfig(minLoudness = 24f)
        val quietSnores = TestSounds(40.0).snoring(11.0, 32.0, period = 3.0, level = 40.0).samples()
        assertEquals(SetupVerdict.DETECTED, check(quietSnores, check(quietSnores, loud).suggestion!!).verdict)
    }

    /** The sounds stay the same, so the result follows the sliders like that of a night that is over. */
    @Test
    fun theResultFollowsTheSettings() {
        val accumulator = SetupCheckAccumulator(7f)
        val buffer = ShortArray(1024)
        for (from in 0..snoring.size - 1024 step 1024) {
            snoring.copyInto(buffer, 0, from, from + 1024)
            accumulator.add(buffer, 1024)
        }
        val check = accumulator.finish()
        val strict = DetectionConfig(minSeries = 9)
        assertEquals(listOf(SetupVerdict.DETECTED, SetupVerdict.NOT_DETECTED, SetupVerdict.DETECTED), listOf(DetectionConfig(), strict, DetectionConfig()).map { check.report(it).verdict })
        assertEquals("What it suggests is enough", SetupVerdict.DETECTED, check.report(check.report(strict).suggestion!!).verdict)
        assertEquals(9f, check.report(strict).row(Criterion.REPETITION).threshold)
    }
}
