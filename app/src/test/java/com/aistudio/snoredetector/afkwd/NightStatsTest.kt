package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.ChangeKind
import com.aistudio.snoredetector.afkwd.data.ChangeMarker
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightStatus
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.NightTags
import com.aistudio.snoredetector.afkwd.data.PeriodComparison
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.allSessions
import com.aistudio.snoredetector.afkwd.data.monitoredSeconds
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightStatsTest {

    private val lisbon = TimeZone.getTimeZone("Europe/Lisbon")
    private val tokyo = TimeZone.getTimeZone("Asia/Tokyo")

    private fun time(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0, zone: TimeZone = lisbon): Long =
        GregorianCalendar(zone).apply {
            clear()
            set(year, month - 1, day, hour, minute)
        }.timeInMillis

    private fun session(
        start: Long,
        monitoredMinutes: Double = 480.0,
        events: Int = 0,
        snoreMinutes: Double = 0.0,
        longest: Double = 0.0,
        avgPeak: Float? = null,
        background: Float? = null,
        version: String? = "1.2.0",
        settings: String? = "a",
        backfilled: Boolean = false
    ) = MonitoringSession(
        startTime = start,
        endTime = start + (monitoredMinutes * 60_000).toLong(),
        monitoredMinutes = monitoredMinutes,
        snoreEventCount = events,
        totalSnoreMinutes = snoreMinutes,
        longestEpisodeSeconds = longest,
        avgPeakDb = avgPeak,
        maxPeakDb = avgPeak,
        backgroundDb = background,
        appVersion = version,
        detectionSettings = settings,
        isBackfilled = backfilled
    )

    /** A night on [day] whose score is exactly [score]. */
    private fun scoredNight(day: Long, score: Int, status: NightStatus = NightStatus.OK): NightSummary {
        val snoreMinutes = score * 480 / 100.0 // A point per percent of 8 h
        val start = NightStats.epochDayToUtcMillis(day) + 22 * 3_600_000L
        val utc = TimeZone.getTimeZone("UTC")
        val night = NightStats.summarize(listOf(session(start, snoreMinutes = snoreMinutes)), utc).single()
        return night.copy(status = status, breakdown = night.breakdown?.copy(score = score))
    }

    @Test
    fun beforeAndAfterMidnightAreTheSameNight() {
        val before = NightStats.nightEpochDay(time(2026, 3, 10, 23, 50), lisbon)
        val after = NightStats.nightEpochDay(time(2026, 3, 11, 0, 20), lisbon)
        val morning = NightStats.nightEpochDay(time(2026, 3, 11, 7, 30), lisbon)
        assertEquals(before, after)
        assertEquals(before, morning)
    }

    @Test
    fun noonStartsTheNextNight() {
        val lateMorning = NightStats.nightEpochDay(time(2026, 3, 11, 11, 59), lisbon)
        val noon = NightStats.nightEpochDay(time(2026, 3, 11, 12, 0), lisbon)
        assertEquals(lateMorning + 1, noon)
    }

    @Test
    fun nightIsNamedAfterTheDateItBegan() {
        val day = NightStats.nightEpochDay(time(2026, 3, 11, 2, 0), lisbon)
        val expected = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2026, Calendar.MARCH, 10)
        }.timeInMillis
        assertEquals(expected, NightStats.epochDayToUtcMillis(day))
    }

    @Test
    fun nightFollowsTheLocalClockNotUtc() {
        // 16:00 UTC is 01:00 the next day in Tokyo, which belongs to the night that began that evening.
        val instant = time(2026, 3, 10, 16, 0, TimeZone.getTimeZone("UTC"))
        assertEquals(
            NightStats.nightEpochDay(time(2026, 3, 10, 23, 0, tokyo), tokyo),
            NightStats.nightEpochDay(instant, tokyo)
        )
    }

    @Test
    fun nightsAcrossDaylightSavingChangeStayConsecutive() {
        // Clocks go forward in Lisbon at 01:00 on 29 March 2026.
        val saturday = NightStats.nightEpochDay(time(2026, 3, 28, 23, 0), lisbon)
        val duringChange = NightStats.nightEpochDay(time(2026, 3, 29, 3, 0), lisbon)
        val sunday = NightStats.nightEpochDay(time(2026, 3, 29, 23, 0), lisbon)
        assertEquals(saturday, duringChange)
        assertEquals(saturday + 1, sunday)
    }

    @Test
    fun sessionsOfOneNightAreMergedBeforeScoring() {
        val nights = NightStats.summarize(
            listOf(
                session(time(2026, 3, 11, 2, 0), monitoredMinutes = 300.0, events = 10, snoreMinutes = 5.0, longest = 40.0, avgPeak = 60f, background = 40f),
                session(time(2026, 3, 10, 23, 0), monitoredMinutes = 100.0, events = 30, snoreMinutes = 15.0, longest = 90.0, avgPeak = 70f, background = 44f)
            ),
            lisbon
        )

        val night = nights.single()
        assertEquals(2, night.sessionCount)
        assertEquals(400.0, night.monitoredMinutes, 0.001)
        assertEquals(40, night.snoreEventCount)
        assertEquals(20.0, night.totalSnoreMinutes, 0.001)
        assertEquals(90.0, night.longestEpisodeSeconds, 0.001)
        assertEquals(67.5f, night.avgPeakDb!!, 0.001f)     // Weighted by events
        assertEquals(41.0f, night.backgroundDb!!, 0.001f)  // Weighted by monitored time
        assertEquals(26.5, night.breakdown!!.loudness!!, 0.001)
        assertEquals(5.0, night.breakdown!!.snoringPercent, 0.001) // 20 of 400 min
        assertEquals(time(2026, 3, 10, 23, 0), night.startTime)
    }

    /** From [hour]:[minute] of a day in March 2026, for so many [hours]. */
    private fun run(day: Int, hour: Int, minute: Int, hours: Double) = session(time(2026, 3, day, hour, minute), monitoredMinutes = hours * 60, events = 1, snoreMinutes = 1.0)

    private fun nightsOf(vararg sessions: MonitoringSession) = NightStats.summarize(sessions.toList().shuffled(java.util.Random(1)), lisbon)

    @Test
    fun thereIsOnlyOneLastNight() {
        val sunday = NightStats.nightEpochDay(time(2026, 3, 8, 23, 0), lisbon)
        for ((day, hour) in listOf(9 to 0, 9 to 3, 9 to 7, 9 to 11, 9 to 12, 9 to 18, 9 to 23)) {
            val now = time(2026, 3, day, hour, 30)
            assertEquals("Monday $hour:30", listOf(sunday), (sunday - 3..sunday + 3).filter { NightStats.isLastNight(it, now, lisbon) })
        }
        assertEquals("After midnight, it is the one that began on Monday", listOf(sunday + 1), (sunday - 3..sunday + 3).filter { NightStats.isLastNight(it, time(2026, 3, 10, 0, 30), lisbon) })
    }

    @Test
    fun whoeverGoesOnLaterStillHasTheSameNight() {
        for ((name, sessions) in listOf(
            "up for a moment" to listOf(run(10, 22, 30, 3.5), run(11, 2, 20, 4.5)),
            "three times" to listOf(run(10, 22, 0, 1.0), run(11, 0, 30, 2.0), run(11, 5, 0, 2.0)),
            "awake for five hours" to listOf(run(10, 22, 0, 1.5), run(11, 4, 30, 2.5)),
            "slept in until the afternoon" to listOf(run(11, 3, 0, 6.0), run(11, 11, 45, 2.0)),
            "after a night shift" to listOf(run(11, 8, 0, 3.5), run(11, 12, 15, 3.0)),
            "tried out before going to bed" to listOf(run(10, 20, 45, 0.05), run(10, 22, 30, 8.0))
        )) {
            val night = nightsOf(*sessions.toTypedArray()).single()
            assertEquals(name, sessions.size, night.sessionCount)
            assertEquals(name, sessions.sumOf { it.monitoredMinutes }, night.monitoredMinutes, 0.001)
            assertEquals(name, sessions.size, night.snoreEventCount)
            assertEquals("$name: the evening on which it began", NightStats.nightEpochDay(time(2026, 3, 10, 22, 0), lisbon), night.epochDay)
            assertTrue(name, night.isAtNight)
        }
    }

    @Test
    fun timeWithoutSnoringCounts() {
        fun night(day: Int, snoreMinutes: Double) = session(time(2026, 3, day, 22, 30), events = if (snoreMinutes > 0) 5 else 0, snoreMinutes = snoreMinutes)
        val nights = nightsOf(night(10, 192.0), night(11, 0.0), night(12, 0.0), night(13, 0.0))
        assertEquals(listOf(40, 0, 0, 0), nights.map { it.score })
        assertEquals("Quiet nights lower the average", 10.0, NightStats.trendNights(nights, includeShort = false).mapNotNull { it.score }.average(), 0.001)
        assertEquals(10.0, NightStats.movingAverage(nights).last().value, 0.001)

        // Whoever goes on after a break without snoring has a better night, not the same one
        val snoring = session(time(2026, 3, 10, 22, 30), monitoredMinutes = 240.0, events = 5, snoreMinutes = 96.0)
        assertEquals(listOf(40, 20), listOf(nightsOf(snoring), nightsOf(snoring, session(time(2026, 3, 11, 3, 0), monitoredMinutes = 240.0))).map { it.single().score })
    }

    @Test
    fun whatHistoryListsIsWhatCounts() {
        // Also if it is only some seconds. Whoever stops at once has measured nothing
        val sessions = listOf(session(time(2026, 3, 10, 20, 0), monitoredMinutes = 0.3), session(time(2026, 3, 10, 20, 5), monitoredMinutes = 0.0), run(10, 22, 30, 8.0))
            .mapIndexed { i, session -> session.copy(id = i + 1L, detectionSettings = DetectionConfig().toSnapshot()) }
        val night = nightsOf(*sessions.toTypedArray()).single()
        assertEquals(480.3, night.monitoredMinutes, 0.001)
        assertEquals(listOf(1L, 3L), night.sessionIds)
        val event = SnoreEvent(1, time(2026, 3, 11, 1, 0), 60.0, 50f, sessionId = 3)
        val listed = allSessions(listOf(event), sessions)
        assertEquals(night.sessionIds.reversed(), listed.map { it.recorded?.id })
        assertEquals("Their times add up to that of the night", night.monitoredMinutes * 60, listed.sumOf { NightEntry.of(it.recorded, it.events).monitoredSeconds }, 0.001)

        // A microphone that gave no sound all night must not go unnoticed
        val silent = sessions[2].copy(snoreEventCount = 0, monitoredMinutes = 0.0, microphoneGapMinutes = 480.0)
        assertEquals(1, allSessions(emptyList(), listOf(silent)).size)
        assertNull(nightsOf(silent).single().score)
    }

    @Test
    fun aNapOrATestByDayIsNotPartOfTheNight() {
        val nights = nightsOf(run(10, 22, 30, 8.0), run(11, 11, 30, 0.05), run(11, 16, 0, 1.0), run(11, 22, 30, 7.0))
        assertEquals(listOf(8.0 * 60, 3.0, 60.0, 7.0 * 60), nights.map { it.monitoredMinutes })
        assertEquals(listOf(true, false, false, true), nights.map { it.isAtNight })
        // In trends, every date has one value, and that is the night
        assertEquals(listOf(8.0 * 60, 7.0 * 60), NightStats.onePerDate(nights).map { it.monitoredMinutes })
    }

    @Test
    fun twoShortRunsTogetherCanMakeAReliableNight() {
        val nights = NightStats.summarize(
            listOf(
                session(time(2026, 3, 10, 23, 0), monitoredMinutes = 70.0),
                session(time(2026, 3, 11, 1, 0), monitoredMinutes = 70.0)
            ),
            lisbon
        )
        assertEquals(NightStatus.OK, nights.single().status)
    }

    @Test
    fun nightsAreSortedOldestFirst() {
        val nights = NightStats.summarize(
            listOf(session(time(2026, 3, 12, 23, 0)), session(time(2026, 3, 10, 23, 0))),
            lisbon
        )
        assertEquals(2, nights.size)
        assertEquals(nights[0].epochDay + 2, nights[1].epochDay)
    }

    @Test
    fun shortNightIsFlaggedAndLeftOutOfTrendsByDefault() {
        val nights = NightStats.summarize(
            listOf(
                session(time(2026, 3, 10, 23, 0), monitoredMinutes = 119.0),
                session(time(2026, 3, 11, 23, 0), monitoredMinutes = 120.0)
            ),
            lisbon
        )
        assertEquals(NightStatus.TOO_SHORT, nights[0].status)
        assertEquals(NightStatus.OK, nights[1].status)
        assertEquals(listOf(nights[1]), NightStats.trendNights(nights, includeShort = false))
        assertEquals(nights, NightStats.trendNights(nights, includeShort = true))
    }

    @Test
    fun backfilledNightHasNoScoreAndNeverEntersTrends() {
        val night = NightStats.summarize(
            listOf(session(time(2026, 3, 10, 23, 0), monitoredMinutes = 0.0, events = 40, snoreMinutes = 9.0, backfilled = true, version = null, settings = null)),
            lisbon
        ).single()

        assertEquals(NightStatus.NO_MONITORED_TIME, night.status)
        assertNull(night.score)
        assertEquals(40, night.snoreEventCount)
        assertEquals(emptyList<NightSummary>(), NightStats.trendNights(listOf(night), includeShort = true))
    }

    @Test
    fun backfilledEventsDoNotInflateARealSessionOfTheSameNight() {
        val real = session(time(2026, 3, 11, 1, 0), events = 4, snoreMinutes = 8.0)
        val alone = NightStats.summarize(listOf(real), lisbon).single()
        val mixed = NightStats.summarize(
            listOf(session(time(2026, 3, 10, 23, 0), monitoredMinutes = 0.0, events = 500, snoreMinutes = 120.0, backfilled = true), real),
            lisbon
        ).single()

        assertEquals(alone.score, mixed.score)
        assertEquals(NightStatus.OK, mixed.status)
    }

    @Test
    fun movingAverageUsesCalendarDaysNotRows() {
        val nights = listOf(
            scoredNight(100, 10),
            scoredNight(101, 20),
            scoredNight(104, 60), // Three days after 101, but not in the window of 100
            scoredNight(120, 80)  // Alone in its window after the gap
        )
        val average = NightStats.movingAverage(nights)
        assertEquals(listOf(15.0, 30.0, 40.0, 80.0), average.map { it.value })
        assertEquals(listOf(100L, 101L, 104L, 120L), average.map { it.epochDay })
    }

    @Test
    fun comparisonUsesAdjacentWindowsAndReportsChange() {
        val today = 1000L
        val nights = listOf(
            scoredNight(today - 60, 90), // Outside both windows
            scoredNight(today - 59, 40), // First day of the previous window
            scoredNight(today - 30, 60), // Last day of the previous window
            scoredNight(today - 29, 30), // First day of the recent window
            scoredNight(today, 40)
        )
        val result = NightStats.comparePeriods(nights, today, days = 30)

        assertEquals(50.0, result.previousAverage!!, 0.001)
        assertEquals(35.0, result.recentAverage!!, 0.001)
        assertEquals(2, result.previousNights)
        assertEquals(2, result.recentNights)
        assertEquals(-15.0, result.change!!, 0.001)
        assertEquals(-30.0, result.percentChange!!, 0.001)
    }

    @Test
    fun comparisonNeedsBothPeriods() {
        val result = NightStats.comparePeriods(listOf(scoredNight(1000, 30)), 1000, days = 30)
        assertEquals(30.0, result.recentAverage!!, 0.001)
        assertNull(result.previousAverage)
        assertNull(result.change)
        assertNull(result.percentChange)
    }

    @Test
    fun percentChangeFromZeroIsUndefined() {
        val result = PeriodComparison(recentAverage = 20.0, previousAverage = 0.0, recentNights = 3, previousNights = 3)
        assertEquals(20.0, result.change!!, 0.001)
        assertNull(result.percentChange)
    }

    @Test
    fun markersShowVersionAndSettingsChanges() {
        val nights = NightStats.summarize(
            listOf(
                session(time(2026, 3, 8, 23, 0), monitoredMinutes = 0.0, events = 5, version = null, settings = null, backfilled = true),
                session(time(2026, 3, 9, 23, 0), version = "1.2.0", settings = "a"),
                session(time(2026, 3, 10, 23, 0), version = "1.2.0", settings = "a"),
                session(time(2026, 3, 11, 23, 0), version = "1.3.0", settings = "a"),
                session(time(2026, 3, 12, 23, 0), version = "1.3.0", settings = "b")
            ),
            lisbon
        )
        assertEquals(
            listOf(
                ChangeMarker(nights[3].epochDay, ChangeKind.APP_UPDATE),
                ChangeMarker(nights[4].epochDay, ChangeKind.SETTINGS)
            ),
            NightStats.changeMarkers(nights)
        )
    }

    @Test
    fun tagsAreComparedOnlyWhenThereAreNightsWithAndWithoutThem() {
        fun night(day: Long, hours: Double, tags: String?) = MonitoringSession(
            id = day, startTime = day * 86_400_000L + 79_200_000L, endTime = day * 86_400_000L + 90_000_000L,
            monitoredMinutes = 480.0, snoreEventCount = 10, totalSnoreMinutes = hours * 60, tags = tags
        )
        val utc = TimeZone.getTimeZone("UTC")
        val nights = NightStats.summarize(
            listOf(night(100, 2.0, "Alcohol\nEarplugs"), night(101, 0.5, "Earplugs"), night(102, 1.0, "Alcohol\nEarplugs")), utc
        )

        val comparison = NightStats.compareTags(nights).single()

        assertEquals("Alcohol", comparison.tag)
        assertEquals(2, comparison.nightsWith)
        assertEquals(1, comparison.nightsWithout)
        assertTrue(comparison.averageWith > comparison.averageWithout)
        assertEquals(setOf("Alcohol", "Earplugs"), nights.first().tags)
    }

    @Test
    fun tagTextIsCleanedAndStoredOnePerLine() {
        assertEquals("Red wine, 2 glasses", NightTags.clean("  Red   wine,\n2 glasses "))
        assertEquals(null, NightTags.clean("  "))
        assertEquals(NightTags.MAX_LENGTH, NightTags.clean("x".repeat(99))!!.length)
        assertEquals(setOf("A, b", "C"), NightTags.parse(NightTags.format(setOf("C", "A, b"))))
        assertEquals(null, NightTags.format(emptySet()))
    }
}
