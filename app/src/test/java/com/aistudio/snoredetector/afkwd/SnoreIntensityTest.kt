package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.IntensityGrader
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class SnoreIntensityTest {
    private val hour = 3_600_000L

    /** Forty episodes 11 to 26 dB above the room. */
    private fun night(number: Int, shift: Float = 0f, background: Float? = 30f, seconds: Double = 6.0): SnoreSession {
        val start = number * 24 * hour
        val events = (0 until 40).map { event(number * 100 + it, start + it * 60_000, 11f + (it * 7 % 16) + shift, seconds) }
        return SnoreSession(events, MonitoringSession(id = number + 1L, startTime = start, endTime = start + 8 * hour,
            monitoredMinutes = 480.0, backgroundDb = background))
    }

    private fun event(id: Int, time: Long, aboveRoom: Float, seconds: Double) = SnoreEvent(
        id = id, timestamp = time, durationSeconds = seconds, maxDb = 30f + aboveRoom, peakDb = 36f + aboveRoom,
        aboveRoomDb = aboveRoom, likeness = 80f, snoreCount = 3
    )

    /** The same night as versions up to 1.1.1 stored it. */
    private fun SnoreSession.old(background: Float?) = SnoreSession(
        events.map { it.copy(maxDb = it.maxDb + 24, maxRms = 10f.pow((it.maxDb + 30 - 120) / 20), peakDb = null, aboveRoomDb = null, likeness = null, snoreCount = null) },
        recorded?.copy(backgroundDb = background)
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
        assertEquals(11f, all.getValue(0).aboveRoomDb!!, 0.01f)
    }

    @Test
    fun oldNightsAreGradedByTheirOwnScale() {
        val old = night(0).old(background = 41f)
        val before = IntensityGrader.grade(listOf(old))
        assertTrue(before.values.map { it.grade }.toSet().size >= 3)
        assertEquals(27f, before.getValue(0).aboveRoomDb!!, 0.01f) // between 65 and 71 dB, over 41
        // Neither changes the grades of the other
        assertEquals(grades(night(1), of = 1), grades(old, night(1), of = 1))
        // A more sensitive microphone raised both, which changes nothing
        val louder = SnoreSession(old.events.map { it.copy(maxDb = it.maxDb + 10, maxRms = it.maxRms * 10f.pow(0.5f)) }, old.recorded!!.copy(backgroundDb = 51f))
        assertEquals(before.mapValues { it.value.grade }, IntensityGrader.grade(listOf(louder)).mapValues { it.value.grade })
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
        val short = event(90, 90 * 60_000, 18f, 1.0)
        val long = event(91, 91 * 60_000, 18f, 40.0)
        val all = IntensityGrader.grade(listOf(base.copy(events = base.events + short + long)))
        assertTrue(all.getValue(90).grade < all.getValue(91).grade)
    }

    @Test
    fun laterNightsDoNotChangeEarlierGrades() {
        assertEquals(grades(night(0), of = 0), grades(night(1, shift = 15f), night(0), of = 0))
    }

    @Test
    fun nightsWithoutAMeasuredBackgroundAreGradedToo() {
        val old = SnoreSession(night(0).old(background = null).events)
        val all = IntensityGrader.grade(listOf(old))
        assertEquals(40, all.size)
        assertNull(all.getValue(0).aboveRoomDb)
        assertTrue(IntensityGrader.grade(emptyList()).isEmpty())
    }

    @Test
    fun theLoudestMomentIsKnownForOldEntriesToo() {
        assertEquals(66f, SnoreEvent(1, 0, 2.0, maxDb = 60f, maxRms = 10f.pow(-54f / 20)).loudestDb, 0.01f)
        assertEquals(60f, SnoreEvent(1, 0, 2.0, maxDb = 60f).loudestDb, 0f)
        assertEquals(47f, event(1, 0, 11f, 2.0).loudestDb, 0f)
    }
}
