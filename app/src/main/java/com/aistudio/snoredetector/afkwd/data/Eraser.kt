package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import androidx.room.withTransaction
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Deletes what the user no longer wants, in every place where it was stored. Whatever the app shows follows from what is
 * left. See "Deleting" in CONCEPT.md. The session that is going on is left out.
 */
class Eraser(context: Context, private val database: AppDatabase = AppDatabase.getDatabase(context)) {
    private val recordings = SessionRecordingStore.directory(context)
    private val sessionDao = database.sessionDao()

    suspend fun delete(what: ToDelete, how: Deletion) = withContext(Dispatchers.IO) {
        val sessions = finished().filter { it.id in what.sessions }
        when (how) {
            Deletion.RECORDING -> {
                sessions.forEach(::deleteRecordings)
                deleteSound(what.times)
            }
            Deletion.ENTRY -> {
                sessions.forEach { delete(it) }
                deleteTimes(what.times)
            }
            Deletion.FALSE_ALARM -> deleteEvents(what.episodes)
        }
    }

    private suspend fun finished(): List<MonitoringSession> = sessionDao.getAllSessionsOnce().filter { it.id != SnoreDetectionService.activeSessionId.value }

    /** With everything that belongs to it, as if it had never been. */
    private suspend fun delete(session: MonitoringSession) {
        deleteRecordings(session)
        deleteEvents(sessionDao.getEventsForSession(session.id))
        deleteNotes(listOf(session.startTime..session.endTime))
        sessionDao.deleteSessionById(session.id)
        database.traceDao().deleteOrphans()
    }

    private fun deleteRecordings(session: MonitoringSession) = SessionRecordingStore.of(recordings, session).forEach { SessionRecordingStore.delete(recordings, it) }

    private suspend fun deleteSound(times: List<LongRange>) {
        SessionRecordingStore.cutOut(recordings, times)
        // In version 1, a recording belonged to its episode
        val old = database.snoreDao().getAllEventsOnce().filter { it.audioFilePath != null && it.isIn(times) }
        old.forEach { File(it.audioFilePath!!).delete() }
        for (part in old.chunked(MOST_VALUES)) database.snoreDao().removeRecordings(part.map { it.id })
    }

    private suspend fun deleteEvents(events: List<SnoreEvent>) = SnoreRepository(database.snoreDao(), sessionDao = sessionDao).deleteEvents(events)

    /** The recordings first: that makes room for the rest, and as long as something is left to hear, there is an entry that says so. */
    private suspend fun deleteTimes(times: List<LongRange>) {
        if (times.isEmpty()) return
        deleteSound(times)
        database.withTransaction {
            val changed = finished().filter { session -> times.any { it.overlaps(session.startTime - EDGE_MILLIS..session.endTime + EDGE_MILLIS) } }
            changed.forEach { deleteTimes(it, times) }
            // Also with what was deleted earlier
            deleteNotes(sessionDao.getAllSessionsOnce().flatMap { SessionGap.decode(it.gaps) }.filter { it.reason == Gap.DELETED }.map { it.startMillis..it.endMillis } + times)
            // Of versions that knew no sessions
            deleteEvents(database.snoreDao().getAllEventsOnce().filter { it.sessionId == null && it.isIn(times) })
            deleteEmptyNights(changed.map { it.id }.toSet())
        }
    }

    private suspend fun deleteTimes(session: MonitoringSession, times: List<LongRange>) {
        val events = sessionDao.getEventsForSession(session.id)
        val (cut, untouched) = events.partition { it.isIn(times) }
        // Version 1 only knew the snoring, so nothing can be said about the time between two episodes
        if (session.isBackfilled) return deleteEvents(cut)

        val trace = database.traceDao().get(session.id)?.let { TraceCodec.decode(it.data) }?.without(times)
        val changed = session.copy(
            gaps = SessionGap.encode(SessionGap.decode(session.gaps).withDeleted(times.mapNotNull { it.within(session.startTime..session.endTime) })),
            soundCount = trace?.points?.size ?: session.soundCount
        )
        val rests = cut.flatMap { event ->
            (event.timestamp..event.endMillis).without(times).mapIndexed { i, time ->
                // Whoever looks at an episode still finds what is left of it
                event.copy(id = if (i == 0) event.id else 0, timestamp = time.first, durationSeconds = (time.last - time.first) / 1000.0, audioFilePath = null)
            }
        }.let { if (trace == null) it else it.measuredIn(trace, changed, untouched) }

        deleteEvents(cut)
        database.snoreDao().insertEvents(rests)
        if (trace != null) database.traceDao().save(SessionTrace(session.id, TraceCodec.encode(trace)))
        val left = sessionDao.getEventsForSession(session.id)
        sessionDao.updateSession(changed.withSummary(left).let { if (trace == null) it else it.withHeard(left, trace.points) })
    }

    /** What is left of episodes, with the values of what is left of them. Without a snore, there is none left. */
    private fun List<SnoreEvent>.measuredIn(trace: Trace, session: MonitoringSession, others: List<SnoreEvent>): List<SnoreEvent> {
        val night = NightTrace.of(listOf(SnoreSession(others + this, session)), mapOf(session.id to trace))
        return mapNotNull { rest ->
            night.episodes.first { it.range == rest.timestamp..rest.endMillis }.takeIf { it.snores.isNotEmpty() }?.toEvent(night, session.id)?.copy(id = rest.id)
        }
    }

    /** Those about a time of which most is gone. */
    private suspend fun deleteNotes(times: List<LongRange>) {
        val gone = database.noteDao().getAllOnce().filter { note ->
            val whole = note.startMillis..note.endMillis
            whole.without(times).sumOf { it.last - it.first } * 2 <= whole.last - whole.first
        }
        for (part in gone.chunked(MOST_VALUES)) database.noteDao().delete(part.map { it.id })
    }

    /** They would only say that they were deleted. */
    private suspend fun deleteEmptyNights(changed: Set<Long>) {
        val nights = NightStats.groupIntoNights(sessionDao.getAllSessionsOnce(), { it.startTime }, { it.endTime })
        for (night in nights) if (night.any { it.id in changed } && night.all { it.monitoredMinutes == 0.0 && !it.isBackfilled && it.id != SnoreDetectionService.activeSessionId.value }) {
            night.forEach { delete(it) }
        }
    }

    private companion object {
        /** SQLite limits the number of values in one statement. */
        const val MOST_VALUES = 500

        /** The times of entries are rounded. */
        const val EDGE_MILLIS = 1_000L
    }
}

private fun SnoreEvent.isIn(times: List<LongRange>) = times.any { it.overlaps(timestamp..endMillis) }

private fun LongRange.within(limits: LongRange): LongRange? = (maxOf(first, limits.first)..minOf(last, limits.last)).takeIf { it.last > it.first }

/** What was deleted takes the place of whatever was there. */
private fun List<SessionGap>.withDeleted(times: List<LongRange>): List<SessionGap> {
    val (deleted, others) = partition { it.reason == Gap.DELETED }
    // The times of entries are rounded, so there can be a moment between two that follow each other
    val all = (deleted.map { it.startMillis..it.endMillis } + times).merged(closeMillis = 1_000)
    val rests = others.flatMap { gap -> (gap.startMillis..gap.endMillis).without(all).map { SessionGap(it.first, it.last, gap.reason) } }
    return (rests + all.map { SessionGap(it.first, it.last, Gap.DELETED) }).sortedBy { it.startMillis }
}

/** Nothing is left of what was heard in these [times], and of how loud the room was. */
private fun Trace.without(times: List<LongRange>): Trace {
    val all = times.merged()
    return Trace(
        startMillis, points.filter { point -> all.none { it.overlaps(point.startMillis..point.endMillis) } },
        roomDb.mapIndexed { minute, level ->
            val start = startMillis + minute * Trace.ROOM_STEP_MILLIS
            if (all.any { it.first <= start && it.last >= start + Trace.ROOM_STEP_MILLIS }) Trace.gapValue(Gap.DELETED) else level
        }
    )
}
