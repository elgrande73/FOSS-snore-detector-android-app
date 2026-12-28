package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.SnoreScore
import com.aistudio.snoredetector.afkwd.ui.scoreExplanation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnoreScoreTest {
    private fun score(monitored: Double, snoring: Double, loudness: Double?) = SnoreScore.calculate(monitored, snoring, loudness)!!.score

    @Test
    fun theScoreFollowsTheDocumentedFormula() {
        assertEquals(0, score(480.0, 0.0, null))
        assertEquals("10% at usual loudness", 20, score(480.0, 48.0, 16.0))
        assertEquals("Faint snoring counts half", 10, score(480.0, 48.0, 8.0))
        assertEquals("Loud snoring counts one and a half times", 30, score(480.0, 48.0, 24.0))
        assertEquals(25, score(480.0, 48.0, 20.0))
        assertEquals("Half the night is the most", 100, score(480.0, 240.0, 16.0))
        assertEquals(100, score(480.0, 480.0, 40.0))
    }

    @Test
    fun beyondItsLimitsLoudnessChangesNothing() {
        assertEquals(score(480.0, 48.0, 8.0), score(480.0, 48.0, -3.0))
        assertEquals(score(480.0, 48.0, 24.0), score(480.0, 48.0, 60.0))
        assertEquals("Unknown loudness counts as usual", 20, score(480.0, 48.0, null))
    }

    @Test
    fun onlyTheShareOfTheNightCountsNotItsLength() {
        assertEquals(score(240.0, 24.0, 16.0), score(480.0, 48.0, 16.0))
        assertNull(SnoreScore.calculate(0.0, 5.0, 10.0))
    }

    @Test
    fun theExplanationUsesTheNumbersOfTheNight() {
        val text = scoreExplanation(SnoreScore.calculate(480.0, 48.0, 20.0)!!)
        assertTrue(text, "10.0%, so 20.0 points" in text && "20 dB above the room, so 1.3 times" in text)
        assertTrue("times" !in scoreExplanation(SnoreScore.calculate(480.0, 48.0, null)!!))
    }
}
