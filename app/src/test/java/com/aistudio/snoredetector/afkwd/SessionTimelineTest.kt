package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.LiveTraceRecorder
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.allSessions
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LiveReading
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.ui.eventAtListIndex
import com.aistudio.snoredetector.afkwd.ui.length
import com.aistudio.snoredetector.afkwd.ui.listIndexOf
import com.aistudio.snoredetector.afkwd.ui.moved
import com.aistudio.snoredetector.afkwd.ui.ticks
import com.aistudio.snoredetector.afkwd.ui.zoomed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** The logic behind the session timeline and the live chart. */
class SessionTimelineTest {
    private val hour = 3_600_000L
    private val night = 0L..8 * hour

    @Test
    fun zoomingKeepsTheChosenTimeInPlace() {
        val zoomed = night.zoomed(2f, at = 2 * hour, limits = night)
        assertEquals(hour..5 * hour, zoomed) // a quarter from the left before and after
        assertEquals(night, zoomed.zoomed(0.5f, at = 2 * hour, limits = night))
    }

    @Test
    fun theWindowStaysInsideTheSessionAndDoesNotGetTooSmall() {
        assertEquals(night, night.zoomed(0.1f, 0, night))
        assertEquals(0L..4 * hour, (2 * hour..6 * hour).moved(-5 * hour, night))
        assertEquals(4 * hour..8 * hour, (2 * hour..6 * hour).moved(5 * hour, night))
        assertEquals(20_000L, night.zoomed(100_000f, hour, night).length)
        // A session shorter than the smallest window is shown as a whole
        assertEquals(0L..5_000L, (0L..5_000L).zoomed(2f, 0, 0L..5_000L))
    }

    @Test
    fun ticksAreRoundLocalTimesAndFit() {
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals(listOf(0L, 2 * hour, 4 * hour, 6 * hour, 8 * hour), night.ticks(6, utc))
        val india = TimeZone.getTimeZone("Asia/Kolkata") // half an hour off
        assertTrue(night.ticks(6, india).all { (it + 5 * hour + hour / 2) % (2 * hour) == 0L })
        assertTrue((10L * hour..10L * hour + 20_000).ticks(5, utc).size in 2..5)
    }

    private fun snore(time: Long, loudness: Float = 15f, likeness: Float = 80f, series: Int = 6, isSnore: Boolean = true) =
        TracePoint(time, 1f, loudness, likeness, series, if (isSnore) null else Rejection.UNSTEADY)

    @Test
    fun otherSettingsCanBeTriedOnARecordedSession() {
        val trace = Trace(
            0, listOf(
                snore(0), snore(4_000), snore(8_000),
                snore(12_000, likeness = 50f, isSnore = false),
                snore(38_999), // less than half a minute after the end of the third
                snore(70_000), // half a minute after the end of the last one: a new episode
                snore(74_000, series = 2, isSnore = false)
            ), emptyList()
        )
        assertEquals(listOf(4, 1), trace.episodes { it.isSnore }.map { it.size })
        assertEquals(listOf(4, 1), trace.episodes { it.meets(DetectionConfig()) }.map { it.size })
        assertEquals(listOf(5, 2), trace.episodes { it.meets(DetectionConfig(minLikeness = 45f, minSeries = 2)) }.map { it.size })
        assertEquals(emptyList<Any>(), trace.episodes { it.meets(DetectionConfig(minLoudness = 20f)) })
    }

    @Test
    fun storingNeverLiftsASoundOverAThreshold() {
        val close = TracePoint(0, 1.09f, 6.99f, 59.9f, 3, Rejection.UNSTEADY)
        val stored = TraceCodec.decode(TraceCodec.encode(Trace(0, listOf(close), emptyList())))!!.points.single()
        assertEquals(TracePoint(0, 1f, 6.75f, 59f, 3, Rejection.UNSTEADY), stored)
    }

    @Test
    fun theSettingsOfASessionCanBeReadBack() {
        val config = DetectionConfig(9f, 45f, 2, ignoreDuringMediaPlayback = false)
        assertEquals(config, parseDetectionSnapshot(config.toSnapshot()))
        assertEquals("Betas 5 to 8 did not count the sound itself", 5, parseDetectionSnapshot("minLoudness=7.0;minLikeness=60.0;minRepeats=4;ignoreMedia=true")!!.minSeries)
        assertNull(parseDetectionSnapshot(null))
        assertNull(parseDetectionSnapshot("useRms=true;rmsDbThreshold=55.0"))
    }

    private fun session(id: Long, start: Long, minutes: Double = 480.0) =
        MonitoringSession(id = id, startTime = start, endTime = start + 8 * hour, monitoredMinutes = minutes, detectionSettings = DetectionConfig().toSnapshot())

    @Test
    fun nightsWithoutSnoringAreListedToo() {
        val events = listOf(SnoreEvent(7, 50 * hour, 3.0, 50f, sessionId = 2), SnoreEvent(6, 2 * hour, 3.0, 50f, sessionId = 1))
        val sessions = allSessions(events, listOf(session(3, 72 * hour), session(2, 48 * hour), session(4, 24 * hour), session(1, 0), session(5, 90 * hour, minutes = 0.2)))
        assertEquals(listOf(3L, 2L, 4L, 1L), sessions.map { it.recorded?.id })
        assertEquals(sessions.size, sessions.map { it.key }.toSet().size)
        assertEquals(24 * hour to 32 * hour, sessions[2].startMillis to sessions[2].endMillis)

        // Header, header, entry, header, header, entry
        assertEquals(2, listIndexOf(sessions, 7))
        assertEquals(5, listIndexOf(sessions, 6))
        assertEquals(listOf(7, 7, 7, 6, 6, 6), (0..5).map { eventAtListIndex(sessions, it)?.id })
        assertNull(eventAtListIndex(listOf(sessions[0]), 0))
    }

    @Test
    fun theLiveChartKeepsTwoMinutesAndFollowsChangesOfItsSounds() {
        val recorder = LiveTraceRecorder()
        fun sound(start: Long) = Sound(start, 1f, 15f, -50f, -45f, SoundMeasures(1f, 1f, 0.3f, 0.8f), FloatArray(19) { 1f })
        var last: Sound? = null
        for (time in 0L until 300_000L step 64) {
            if (time % 4_000 < 64) last = sound(time - 1_000)
            recorder.add(LiveReading(time, if (time % 256 == 0L) 50f else 30f, 28f, 0f, last, isSnoring = false), time)
        }
        val trace = recorder.snapshot(DetectionConfig())
        assertTrue(trace.levels.size in 460..485)
        assertTrue(trace.levels.first().timeMillis >= 299_000 - 120_000)
        assertTrue("every step keeps its loudest moment", trace.levels.drop(1).all { it.db == 50f })
        assertEquals(30, trace.sounds.size)
        assertEquals(Rejection.NOT_REPEATED, trace.sounds.last().rejection)
    }
}
