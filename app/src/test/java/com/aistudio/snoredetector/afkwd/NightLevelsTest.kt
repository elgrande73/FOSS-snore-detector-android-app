package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.ui.NightLevels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the chart of a night is made of. */
class NightLevelsTest {
    /** Ten minutes with snoring from the second to the third and from the sixth to the seventh. */
    private val session = MonitoringSession(id = 1, startTime = 0, endTime = 600_000, monitoredMinutes = 10.0)
    private val events = listOf(SnoreEvent(1, 120_000, 60.0, 50f, aboveRoomDb = 12f, sessionId = 1), SnoreEvent(2, 360_000, 60.0, 50f, aboveRoomDb = 18f, sessionId = 1))
    private val night: HistoryNight = History.of(events, listOf(session)).nights.single()

    private fun sound(start: Long, loudness: Float, seconds: Float = 1f) = TracePoint(start, seconds, loudness, 80f, 1, Rejection.NOT_REPEATED)

    @Test
    fun everyBarIsAsHighAsItsLoudestSoundAndHasTheColorOfItsSection() {
        val sounds = listOf(sound(30_000, 9f), sound(31_000, 20f), sound(120_000, 10f), sound(150_000, 30f), sound(179_000, 14f), sound(181_000, 25f), sound(599_500, 8f, seconds = 3f))
        val levels = NightLevels.of(night, sounds, 0L..600_000L, 10)
        assertEquals("Sounds in an episode are red, whatever they were. The second one has no known sounds", listOf(0f, 0f, 30f, 0f, 0f, 0f, 18f, 0f, 0f, 0f), levels.snoring.toList())
        assertEquals(listOf(20f, 0f, 0f, 25f, 0f, 0f, 0f, 0f, 0f, 8f), levels.other.toList())
    }

    @Test
    fun fromCloseUpABarIsAsWideAsItsSound() {
        val levels = NightLevels.of(night, listOf(sound(9_000, 40f), sound(12_000, 20f, seconds = 2.5f), sound(21_000, 40f)), 10_000L..20_000L, 10)
        assertEquals(listOf(40f, 0f, 20f, 20f, 20f, 0f, 0f, 0f, 0f, 0f), levels.other.toList())
    }

    @Test
    fun everyMomentBelongsToOneSection() {
        fun at(millis: Long) = night.entries.indexOf(night.entryAt(millis))
        assertEquals("Snoring, and what is around it", 5, night.entries.size)
        assertEquals("The recording begins a second before the first snore", listOf(0, 1, 1, 1, 2), listOf(118_000L, 119_000L, 150_000L, 181_000L, 182_000L).map(::at))
        assertEquals("Before and after the night", listOf(0, 4), listOf(-5_000L, 700_000L).map(::at))
        assertEquals(1, night.episodeNear(100_000, 20_000)!!.event.id)
        assertNull(night.episodeNear(99_000, 20_000))
        assertEquals(2, night.episodeNear(271_000, Long.MAX_VALUE)!!.event.id)
    }

    @Test
    fun aMeasurementOfAMomentIsNoNight() {
        val moment = MonitoringSession(id = 2, startTime = 86_400_600, endTime = 86_401_300, monitoredMinutes = 0.01)
        assertEquals(listOf(night.key), History.of(events, listOf(moment, session)).nights.map { it.key })
        assertEquals(1, History.of(emptyList(), listOf(session)).nights.single().entries.count { it is NightEntry.Quiet })
    }
}
