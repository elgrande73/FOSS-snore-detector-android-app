package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import android.text.format.DateUtils
import kotlin.math.abs

/**
 * Longest silence that still counts as the same session. Long enough that a quiet stretch
 * does not split a night in two, and shorter than the time awake between two nights.
 */
const val SESSION_GAP_MILLIS = 4L * 60L * 60L * 1000L

/**
 * The snore events of one night. [recorded] is the stored monitoring session they belong to. Events
 * without one are grouped by the gaps between them, so their span is that of the events themselves.
 * A night without snoring has no [events], but always [recorded].
 */
data class SnoreSession(val events: List<SnoreEvent>, val recorded: MonitoringSession? = null) {
    private val measured = recorded?.takeUnless { it.isBackfilled }

    val startMillis: Long = listOfNotNull(events.minOfOrNull { it.timestamp }, measured?.startTime).min()
    val endMillis: Long = listOfNotNull(events.maxOfOrNull { it.timestamp }, measured?.endTime).max()

    /** Different for every session in a list. */
    val key: String = recorded?.let { "session_${it.id}" } ?: "events_from_${events.first().id}"
}

/**
 * Splits [events], sorted by timestamp in either direction, into sessions: by the stored session
 * where there is one, and wherever two neighbouring events without one are more than [gapMillis]
 * apart. The order of [events] is preserved.
 */
fun groupEventsIntoSessions(
    events: List<SnoreEvent>,
    recorded: List<MonitoringSession> = emptyList(),
    gapMillis: Long = SESSION_GAP_MILLIS
): List<SnoreSession> {
    val recordedById = recorded.associateBy { it.id }
    val groups = mutableListOf<MutableList<SnoreEvent>>()
    // By ID, not by neighbour: a changed phone clock can interleave the events of two sessions
    val groupById = mutableMapOf<Long, MutableList<SnoreEvent>>()
    var ungrouped: MutableList<SnoreEvent>? = null
    for (event in events) {
        val id = event.sessionId
        if (id != null) {
            groupById.getOrPut(id) { mutableListOf<SnoreEvent>().also(groups::add) }.add(event)
            ungrouped = null
        } else {
            val current = ungrouped?.takeIf { abs(event.timestamp - it.last().timestamp) <= gapMillis }
                ?: mutableListOf<SnoreEvent>().also(groups::add)
            current.add(event)
            ungrouped = current
        }
    }
    return groups.map { SnoreSession(it, recordedById[it.first().sessionId]) }
}

/** What History shows: all sessions, newest first, and how intense their episodes were, by the ID of the event. */
class History(val sessions: List<SnoreSession> = emptyList(), val intensities: Map<Int, SnoreIntensity> = emptyMap()) {
    companion object {
        fun of(events: List<SnoreEvent>, recorded: List<MonitoringSession>): History =
            allSessions(events, recorded).let { History(it, IntensityGrader.grade(it)) }
    }
}

/**
 * All sessions, newest first, including nights in which no snoring was found: that is a result too,
 * and the timeline shows why. Tests of a few seconds are left out.
 */
fun allSessions(events: List<SnoreEvent>, recorded: List<MonitoringSession>): List<SnoreSession> {
    val withSnoring = groupEventsIntoSessions(events, recorded)
    val known = withSnoring.mapNotNull { it.recorded?.id }.toSet()
    val without = recorded.filter { it.id !in known && it.usesHearingScale && it.monitoredMinutes >= 1 }.map { SnoreSession(emptyList(), it) }
    return if (without.isEmpty()) withSnoring else (withSnoring + without).sortedByDescending { it.startMillis }
}

/**
 * Time span of a session as people of the language write it, with 12 or 24 hours as set in Android,
 * for example "Thu, Nov 5, 11:12 PM – Fri, Nov 6, 6:41 AM". The year only appears if it is another one.
 */
fun formatSessionRange(context: Context, session: SnoreSession): String = DateUtils.formatDateRange(
    context, session.startMillis, session.endMillis,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME or
        DateUtils.FORMAT_ABBREV_WEEKDAY or DateUtils.FORMAT_ABBREV_MONTH
)
