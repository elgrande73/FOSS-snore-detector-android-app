package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.IntensityGrader
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.loudestDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class SnoreIntensityTest {
    private val hour = 3_600_000L

    /** Forty snores between 57 and 72 dB, each with a loudest moment 6 dB above its average. */
    private fun night(number: Int, shift: Float = 0f, background: Float? = 38f, seconds: Double = 6.0): SnoreSession {
        val start = number * 24 * hour
        val events = (0 until 40).map { event(number * 100 + it, start + it * 60_000, 57f + (it * 7 % 16) + shift, seconds) }
        return SnoreSession(events, MonitoringSession(id = number + 1L, startTime = start, endTime = start + 8 * hour,
            monitoredMinutes = 480.0, backgroundDb = background))
    }

    private fun event(id: Int, time: Long, db: Float, seconds: Double) = SnoreEvent(
        id = id, timestamp = time, durationSeconds = seconds, maxDb = db, maxRms = 10f.pow((db + 6 - 120) / 20),
        meanZcr = 0.1f, meanBandEnergy = 0.03f, meanLowFreqRatio = 0.5f
    )

    private fun grades(vararg nights: SnoreSession, of: Int): List<IntensityGrade> {
        val all = IntensityGrader.grade(nights.toList())
        return nights.single { it.events.first().id / 100 == of }.events.map { all.getValue(it.id).grade }
    }

    @Test
    fun aNightShowsAllGradesAndLouderIsNeverLower() {
        val night = night(0)
        val all = IntensityGrader.grade(listOf(night))
        assertEquals(IntensityGrade.entries.toSet(), all.values.map { it.grade }.toSet())
        val byLevel = night.events.sortedBy { it.maxDb }.map { all.getValue(it.id).grade }
        assertEquals(byLevel.sorted(), byLevel)
        assertEquals(22f, all.getValue(0).aboveRoomDb!!, 0.01f) // 57 and 63 dB, over 38
    }

    @Test
    fun aMoreSensitiveMicrophoneChangesNothing() {
        assertEquals(grades(night(0), of = 0), grades(night(0, shift = 10f, background = 48f), of = 0))
    }

    @Test
    fun aPhoneThatIsFartherAwayKeepsMostGradesAndNeverMovesOneByTwo() {
        val usual = grades(night(0), night(1), of = 1)
        val farther = grades(night(0), night(1, shift = -6f), of = 1)
        assertTrue(usual.zip(farther).count { (a, b) -> a == b } >= 28)
        assertTrue(usual.zip(farther).all { (a, b) -> a.ordinal - b.ordinal in 0..1 })
    }

    @Test
    fun quietAndLoudSnorersStillDiffer() {
        val usual = grades(night(0), of = 0).count { it >= IntensityGrade.STRONG }
        val quiet = grades(night(0, shift = -16f), of = 0)
        assertTrue(quiet.count { it >= IntensityGrade.STRONG } < usual * 2 / 3)
        assertTrue(quiet.none { it == IntensityGrade.VERY_STRONG })
        assertTrue(grades(night(0, shift = 20f), of = 0).all { it >= IntensityGrade.STRONG })
    }

    @Test
    fun aShortSnoreCountsLessThanALongOne() {
        val base = night(0)
        val short = event(90, 90 * 60_000, 66f, 1.0)
        val long = event(91, 91 * 60_000, 66f, 40.0)
        val all = IntensityGrader.grade(listOf(base.copy(events = base.events + short + long)))
        assertTrue(all.getValue(90).grade < all.getValue(91).grade)
    }

    @Test
    fun laterNightsDoNotChangeEarlierGrades() {
        assertEquals(grades(night(0), of = 0), grades(night(1, shift = 15f), night(0), of = 0))
    }

    @Test
    fun nightsWithoutAMeasuredBackgroundAreGradedToo() {
        val old = SnoreSession(night(0).events)
        val all = IntensityGrader.grade(listOf(old))
        assertEquals(40, all.size)
        assertNull(all.getValue(0).aboveRoomDb)
        assertTrue(IntensityGrader.grade(emptyList()).isEmpty())
    }

    @Test
    fun theLoudestMomentComesFromTheHighestRms() {
        assertEquals(66f, event(0, 0, 60f, 2.0).loudestDb, 0.01f)
        assertEquals(60f, event(0, 0, 60f, 2.0).copy(maxRms = 0f).loudestDb, 0f)
    }
}
