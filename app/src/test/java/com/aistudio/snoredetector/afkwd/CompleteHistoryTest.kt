package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.EntryFilter
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryFilter
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.gapSeconds
import com.aistudio.snoredetector.afkwd.data.withSummary
import com.aistudio.snoredetector.afkwd.ui.HistoryRow
import com.aistudio.snoredetector.afkwd.ui.NightDurations
import com.aistudio.snoredetector.afkwd.ui.eventFrom
import com.aistudio.snoredetector.afkwd.ui.historyRows
import com.aistudio.snoredetector.afkwd.ui.indexOfEvent
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every second in which the app was monitoring is in History exactly once, and all numbers agree. */
class CompleteHistoryTest {
    private val base = 1_790_000_000_000L

    /** Weeks with everything that can happen: breaks, tests, pauses for media, a dead microphone, nights with and without snoring. */
    private class Weeks(seed: Int, base: Long) {
        private val random = Random(seed)
        val sessions = ArrayList<MonitoringSession>()
        val events = ArrayList<SnoreEvent>()

        init {
            var time = base
            repeat(12) { number ->
                time += if (random.nextInt(3) == 0) random.nextLong(3 * HOUR) else random.nextLong(30 * HOUR)
                val start = time
                val length = when (random.nextInt(4)) { 0 -> random.nextLong(400, 90_000); 1 -> random.nextLong(HOUR); else -> random.nextLong(5 * HOUR, 10 * HOUR) }
                val gaps = ArrayList<SessionGap>()
                var at = start + random.nextLong(length)
                while (random.nextInt(3) > 0 && at + 60_000 < start + length) {
                    val end = minOf(at + random.nextLong(60_000, 2 * HOUR), start + length)
                    gaps += SessionGap(at, end, Gap.entries.random(random))
                    at = end + random.nextLong(60_000, HOUR)
                }
                val own = ArrayList<SnoreEvent>()
                at = start + random.nextLong(length)
                while (random.nextInt(12) > 0 && at + 4_000 < start + length) {
                    val seconds = random.nextDouble(3.0, minOf(900.0, (start + length - at) / 1000.0))
                    own += SnoreEvent(events.size + own.size + 1, at, seconds, 50f, sessionId = number + 1L)
                    at += (seconds * 1000).toLong() + random.nextLong(30_000, HOUR)
                }
                events += own
                sessions += MonitoringSession(number + 1L, start, start + length, 0.0, gaps = SessionGap.encode(gaps), detectionSettings = "minLoudness=7.0").withSummary(own)
                time = start + length
            }
        }
    }

    private fun check(history: History, events: List<SnoreEvent>, sessions: List<MonitoringSession>, name: String) {
        for (night in history.nights) {
            // From start to end without a hole
            night.entries.zipWithNext { before, after -> assertEquals(name, before.endMillis, after.startMillis) }
            assertTrue(name, night.entries.all { it.endMillis > it.startMillis })
            assertEquals(name, night.sessions.first().startMillis.toDouble(), night.entries.first().startMillis.toDouble(), 500.0)
            assertEquals(name, night.sessions.last().endMillis.toDouble(), night.entries.last().endMillis.toDouble(), 500.0)
            // Only a break between two sessions has no reason
            val breaks = night.entries.filter { it is NightEntry.NotMonitored && it.reason == null }
            assertTrue(name, breaks.size <= night.sessions.size - 1)

            // The dashboard, the statistics and the score use the same numbers
            val summary = night.summary!!
            assertEquals(name, night.monitoredSeconds, summary.monitoredMinutes * 60, 0.001)
            assertEquals(name, night.snoringSeconds, summary.totalSnoreMinutes * 60, 0.001)
            assertEquals(name, night.events.size, summary.snoreEventCount)
            val quiet = night.entries.filterIsInstance<NightEntry.Quiet>().sumOf { it.seconds }
            assertEquals(name, night.monitoredSeconds, night.snoringSeconds + quiet, 0.001)
            // And they say where the rest of the time went
            val rounding = night.sessions.size + 1.0
            assertEquals(name, breaks.sumOf { it.seconds }, summary.breakMinutes * 60, rounding)
            val missing = Gap.entries.sumOf { night.entries.gapSeconds(it) } + summary.breakMinutes * 60
            assertEquals(name, (summary.endTime - summary.startTime) / 1000.0, summary.monitoredMinutes * 60 + missing, rounding)
        }
        assertEquals("$name: every episode once", events.map { it.id }.sorted(), history.events.map { it.id }.sorted())
        assertEquals("$name: the nights of the statistics", NightStats.summarize(sessions), history.nights.asReversed().map { it.summary })
        // Every filter shows its part, and together they show everything
        val everything = history.nights.associate { it.key to true }
        fun entries(filter: HistoryFilter) = historyRows(history, EntryFilter(filter), everything).filterIsInstance<HistoryRow.Entry>().map { it.entry }
        val all = entries(HistoryFilter.ALL)
        assertEquals("$name: the newest first", history.nights.flatMap { it.entries.asReversed() }, all)
        assertEquals(name, all.filter { it !is NightEntry.NotMonitored }.toSet(), entries(HistoryFilter.SNORING).toSet() + entries(HistoryFilter.QUIET))
        for (filter in HistoryFilter.entries) for (selecting in listOf(false, true)) {
            val rows = historyRows(history, EntryFilter(filter), everything, selecting)
            assertEquals("$name: the list needs different keys", rows.size, rows.map { it.key }.toSet().size)
        }
    }

    @Test
    fun noSecondIsLostWhateverHappens() {
        for (seed in 1..400) {
            val weeks = Weeks(seed, base)
            val listed = weeks.sessions.filter { it.endTime - it.startTime >= 1_000 }.map { it.id }.toSet()
            check(History.of(weeks.events, weeks.sessions), weeks.events, weeks.sessions, "seed $seed")
            assertTrue("seed $seed: every measurement of a second or more is there", History.of(weeks.events, weeks.sessions).sessions.map { it.recorded!!.id }.containsAll(listed))

            // Whoever deletes an episode says that it was no snoring. The time stays
            val left = weeks.events.filter { it.id % 3 != 0 }
            val sessions = weeks.sessions.map { session -> session.withSummary(left.filter { it.sessionId == session.id }) }
            val history = History.of(left, sessions)
            check(history, left, sessions, "seed $seed after deleting")
            for ((before, after) in weeks.sessions zip sessions) if (before.gaps.isNullOrEmpty()) assertEquals("seed $seed", before.monitoredMinutes, after.monitoredMinutes, 0.0001)
        }
    }

    @Test
    fun durationsAlsoAddUpAsTheyAreShown() {
        fun seconds(text: String) = Regex("(\\d+) (h|min|s)").findAll(text).sumOf { it.groupValues[1].toInt() * mapOf("h" to 3600, "min" to 60, "s" to 1).getValue(it.groupValues[2]) }
        val random = Random(3)
        repeat(5_000) {
            val monitored = random.nextInt(1, 43_200) + random.nextInt(2) * 0.5
            val snoring = random.nextDouble() * monitored
            val shown = NightDurations(monitored, snoring)
            // Only a length below ten minutes shows its seconds, and the others can't take that into account
            val tolerance = if (seconds(shown.snoring) < 600 && seconds(shown.monitored) >= 600 || seconds(shown.quiet) < 600 && seconds(shown.monitored) >= 600) 30 else 0
            assertEquals("$shown", seconds(shown.monitored).toDouble(), (seconds(shown.snoring) + seconds(shown.quiet)).toDouble(), tolerance.toDouble())
        }
    }

    /** One night with a break, and one before it. */
    private fun twoNights(): History {
        fun session(id: Long, start: Long, hours: Double) = MonitoringSession(id, start, start + (hours * HOUR).toLong(), 0.0, detectionSettings = "minLoudness=7.0")
        val sessions = listOf(session(1, base, 8.0), session(2, base + 24 * HOUR, 3.0), session(3, base + 28 * HOUR, 4.0))
        val events = listOf(
            SnoreEvent(1, base + HOUR, 600.0, 50f, sessionId = 1), SnoreEvent(2, base + 25 * HOUR, 60.0, 50f, sessionId = 2),
            SnoreEvent(3, base + 26 * HOUR, 60.0, 50f, sessionId = 2), SnoreEvent(4, base + 30 * HOUR, 60.0, 50f, sessionId = 3)
        )
        return History.of(events, sessions.map { session -> session.withSummary(events.filter { it.sessionId == session.id }) })
    }

    private fun describe(row: HistoryRow): String = when (row) {
        is HistoryRow.Night -> "night" + if (row.isOpen) " open" else ""
        is HistoryRow.Session -> "session ${row.session.recorded!!.id}"
        is HistoryRow.Entry -> when (val entry = row.entry) {
            is NightEntry.Snoring -> "episode ${entry.event.id}"
            is NightEntry.Quiet -> "quiet"
            is NightEntry.NotMonitored -> "break"
        }
    }

    @Test
    fun theNewestIsAlwaysAtTheTop() {
        val history = twoNights()
        assertEquals(2, history.nights.size)
        val rows = historyRows(history, EntryFilter(HistoryFilter.ALL), emptyMap())
        assertEquals(listOf("night open", "quiet", "episode 4", "quiet", "break", "quiet", "episode 3", "quiet", "episode 2", "quiet", "night"), rows.map(::describe))
        assertEquals(listOf("night open", "episode 4", "episode 3", "episode 2", "night"), historyRows(history, EntryFilter(HistoryFilter.SNORING), emptyMap()).map(::describe))
        assertEquals(listOf("night", "night open", "quiet", "quiet"), historyRows(history, EntryFilter(HistoryFilter.QUIET), mapOf(history.nights[0].key to false, history.nights[1].key to true)).map(::describe))
        assertEquals(
            "With a break, every part can be ticked", listOf("night open", "session 3", "episode 4", "session 2", "episode 3", "episode 2", "night"),
            historyRows(history, EntryFilter(HistoryFilter.SNORING), emptyMap(), isSelecting = true).map(::describe)
        )
        assertEquals("Autoplay goes on in the same order", listOf(4, 3, 2, 1), history.events.map { it.id })
        assertEquals(6, rows.indexOfEvent(3))
        assertNull("In a night that is closed", rows.indexOfEvent(1))
        assertEquals(listOf(4, 4, 4, 3, 3, 3, 3, 2, 2, 1, 1), rows.indices.map { rows.eventFrom(it)?.id })
    }

    @Test
    fun nightsWithoutSnoringOnlyAppearWhereTheyFit() {
        val quiet = MonitoringSession(9, base, base + 8 * HOUR, 0.0).withSummary(emptyList())
        val history = History.of(emptyList(), listOf(quiet))
        assertEquals(listOf("night open", "quiet"), historyRows(history, EntryFilter(HistoryFilter.ALL), emptyMap()).map(::describe))
        assertEquals(listOf("night open", "quiet"), historyRows(history, EntryFilter(HistoryFilter.QUIET), emptyMap()).map(::describe))
        assertEquals(emptyList<String>(), historyRows(history, EntryFilter(HistoryFilter.SNORING), emptyMap()).map(::describe))
    }

    @Test
    fun ofVersionOneOnlyTheSnoringIsKnown() {
        val events = listOf(SnoreEvent(1, base, 4.0, 50f, sessionId = 1), SnoreEvent(2, base + HOUR, 3.0, 50f, sessionId = 1))
        val night = History.of(events, listOf(MonitoringSession(1, base, base + HOUR + 3_000, 0.0, isBackfilled = true).withSummary(events))).nights.single()
        assertEquals(listOf(1, 2), night.entries.map { (it as NightEntry.Snoring).event.id })
        assertEquals(false, night.isComplete)
        assertEquals(7.0 / 60, night.summary!!.totalSnoreMinutes, 0.001)
    }

    @Test
    fun aSessionOfVersionOneIsNothingWithoutItsEpisodes() {
        // It is deleted with the last one, but a moment later
        val session = MonitoringSession(1, base, base + 4_000, 0.0, isBackfilled = true).withSummary(listOf(SnoreEvent(1, base, 4.0, 50f, sessionId = 1)))
        assertEquals(emptyList<HistoryNight>(), History.of(emptyList(), listOf(session)).nights)
    }

    @Test
    fun nightsStayOpenOrClosedWhenAnotherOneComes() {
        val nights = twoNights().nights
        fun history(vararg shown: HistoryNight) = History(shown.toList())
        val (newest, older) = nights
        assertTrue(history(newest, older).isOpen(newest, emptyMap()))
        assertFalse(history(newest, older).isOpen(older, emptyMap()))
        val chosen = mapOf(older.key to false)
        assertFalse("Closed when it was the newest one", history(older).isOpen(older, chosen))
        assertFalse(history(newest, older).isOpen(older, chosen))
        val opened = mapOf(older.key to true)
        assertTrue(history(newest, older).isOpen(older, opened))
        assertTrue("Also when the newest one is deleted", history(older).isOpen(older, opened))
    }

    @Test
    fun everythingThatIsShownCanBeTicked() {
        val nights = twoNights().nights
        val night: HistoryNight = nights.first()
        fun quiet(vararg of: HistoryNight) = of.flatMap { it.entries }.filterIsInstance<NightEntry.Quiet>().map { it.startMillis }.toSet()
        assertEquals(Selection(setOf(1, 2, 3, 4), setOf(1L, 2L, 3L), quiet(*nights.toTypedArray())), Selection.all(nights, running = null))
        assertEquals("The nights stay", Selection(setOf(1, 2, 3, 4)), Selection.all(nights, null, EntryFilter(HistoryFilter.SNORING)))
        assertEquals("All of them had snoring", Selection(quiet = quiet(*nights.toTypedArray())), Selection.all(nights, null, EntryFilter(HistoryFilter.QUIET)))

        val ticked = Selection().toggle(night, running = null)
        assertEquals(Selection(setOf(2, 3, 4), setOf(2L, 3L), quiet(night)), ticked)
        assertTrue(ticked.contains(night, null))
        assertEquals(Selection(), ticked.toggle(night, null))
        assertEquals("The rest of it", ticked, Selection().toggle(night, night.sessions[0]).toggle(night, null))
        val part = Selection().toggle(night, running = 3)
        assertEquals("What is still being recorded has to stay", setOf(2, 3) to setOf(2L), part.events to part.sessions)
        assertEquals(quiet(night).filter { it < night.sessions[1].startMillis - 500 }.toSet(), part.quiet)
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
