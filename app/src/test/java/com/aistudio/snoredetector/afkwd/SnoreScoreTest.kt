package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.SnoreScore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SnoreScoreTest {
    private fun score(monitored: Double, snoring: Double, loudness: Double?) = SnoreScore.calculate(monitored, snoring, loudness)!!.score

    @Test
    fun theScoreFollowsTheDocumentedFormula() {
        assertEquals(0, score(480.0, 0.0, null))
        assertEquals("10% at usual loudness", 10, score(480.0, 48.0, 16.0))
        assertEquals("Faint snoring counts half", 5, score(480.0, 48.0, 8.0))
        assertEquals("Loud snoring counts one and a half times", 15, score(480.0, 48.0, 24.0))
        assertEquals(13, score(480.0, 48.0, 20.0))
        assertEquals("Heavy snorers see a difference too", listOf(50, 25), listOf(score(480.0, 240.0, 16.0), score(480.0, 120.0, 16.0)))
        assertEquals("Not more than everything", 100, score(480.0, 400.0, 30.0))
        assertEquals(100, score(480.0, 480.0, 40.0))
    }

    @Test
    fun beyondItsLimitsLoudnessChangesNothing() {
        assertEquals(score(480.0, 48.0, 8.0), score(480.0, 48.0, -3.0))
        assertEquals(score(480.0, 48.0, 24.0), score(480.0, 48.0, 60.0))
        assertEquals("Unknown loudness counts as usual", 10, score(480.0, 48.0, null))
    }

    @Test
    fun onlyTheShareOfTheNightCountsNotItsLength() {
        assertEquals(score(240.0, 24.0, 16.0), score(480.0, 48.0, 16.0))
        assertNull(SnoreScore.calculate(0.0, 5.0, 10.0))
    }
}
