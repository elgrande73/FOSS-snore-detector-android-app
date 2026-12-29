package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SESSION_GAP_MILLIS
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.groupEventsIntoSessions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnoreSessionsTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val hour = 60L * 60L * 1000L

    // 2026-11-05 23:00:00 UTC, a Thursday
    private val night = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        .apply { timeZone = utc }
        .parse("2026-11-05 23:00")!!
        .time

    private fun event(id: Int, timestamp: Long) = SnoreEvent(
        id = id,
        timestamp = timestamp,
        durationSeconds = 2.0,
        maxDb = 60f,
        maxRms = 0.04f,
        meanZcr = 0.08f,
        meanBandEnergy = 0.03f,
        meanLowFreqRatio = 0.7f
    )

    @Test
    fun noEventsGiveNoSessions() {
        assertTrue(groupEventsIntoSessions(emptyList()).isEmpty())
    }

    @Test
    fun eventsAtExactlyTheGapStayTogether() {
        val events = listOf(event(2, night + SESSION_GAP_MILLIS), event(1, night))

        assertEquals(1, groupEventsIntoSessions(events).size)
    }

    @Test
    fun eventsJustOverTheGapAreSplit() {
        val events = listOf(event(2, night + SESSION_GAP_MILLIS + 1), event(1, night))

        assertEquals(2, groupEventsIntoSessions(events).size)
    }

    @Test
    fun newestFirstHistoryKeepsItsOrderAcrossTwoNights() {
        val nextNight = night + 24 * hour
        val events = listOf(
            event(4, nextNight + 2 * hour),
            event(3, nextNight),
            event(2, night + 3 * hour),
            event(1, night)
        )

        val sessions = groupEventsIntoSessions(events)

        assertEquals(listOf(listOf(4, 3), listOf(2, 1)), sessions.map { s -> s.events.map { it.id } })
        assertEquals(nextNight, sessions[0].startMillis)
        assertEquals("With the last episode", nextNight + 2 * hour + 2_000, sessions[0].endMillis)
        assertEquals(night, sessions[1].startMillis)
    }

    @Test
    fun oldestFirstEventsAreSplitToo() {
        val events = listOf(event(1, night), event(2, night + 24 * hour))

        assertEquals(2, groupEventsIntoSessions(events).size)
    }

    @Test
    fun csvRowsCarryTheStartOfTheirSessionAndHaveTheOrderOfTheList() {
        val nextNight = night + 24 * hour
        val events = listOf(
            event(3, nextNight + hour),
            event(2, nextNight),
            event(1, night)
        )
        // generateCsvContent formats in the default time zone
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val firstNight = "\"${sdf.format(Date(night))}\""
        val secondNight = "\"${sdf.format(Date(nextNight))}\""

        val lines = AudioExportManager.generateCsvContent(History.of(events, emptyList()).toExport(null).entries).trim().lines()

        assertTrue(lines[0].endsWith(",AudioClip,Session_Start"))
        assertEquals(4, lines.size)
        // As in the list: the newest night first, and each night from its start on
        assertEquals(listOf(nextNight, nextNight + hour, night).map { "$it" }, lines.drop(1).map { it.substringBefore(",") })
        assertEquals(
            listOf(secondNight, secondNight, firstNight),
            lines.drop(1).map { it.substringAfterLast(",") }
        )
        val columns = lines[0].split(",").size
        assertTrue(lines.drop(1).all { line -> line.split(",").size == columns })
    }

    @Test
    fun storedSessionsDecideTheGroupsAndTheirSpan() {
        val recorded = listOf(
            MonitoringSession(id = 1, startTime = night - hour, endTime = night + 9 * hour, monitoredMinutes = 600.0),
            MonitoringSession(id = 2, startTime = night + 10 * hour, endTime = night + 11 * hour, monitoredMinutes = 60.0)
        )
        val events = listOf(
            event(3, night + 10 * hour + 1).copy(sessionId = 2),
            event(2, night + 8 * hour).copy(sessionId = 1), // a quiet stretch longer than the gap
            event(1, night).copy(sessionId = 1)
        )

        val sessions = groupEventsIntoSessions(events, recorded)

        assertEquals(listOf(listOf(3), listOf(2, 1)), sessions.map { s -> s.events.map { it.id } })
        assertEquals(night - hour, sessions[1].startMillis)
        assertEquals(night + 9 * hour, sessions[1].endMillis)
    }

    @Test
    fun interleavedSessionsAreNotSplit() {
        val events = listOf(1L, 2L, 1L).mapIndexed { i, id -> event(i, night - i).copy(sessionId = id) }

        assertEquals(2, groupEventsIntoSessions(events).size)
    }
}
