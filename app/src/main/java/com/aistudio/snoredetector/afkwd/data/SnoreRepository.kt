package com.aistudio.snoredetector.afkwd.data

import android.util.Log
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Repository Pattern separating data layers from VM & Service logic.
 */
class SnoreRepository(
    private val snoreDao: SnoreDao,
    private val errorLogDao: ErrorLogDao? = null,
    private val sessionDao: SessionDao? = null,
    private val traceDao: TraceDao? = null,
    private val noteDao: NoteDao? = null
) {

    val allEvents: Flow<List<SnoreEvent>> = snoreDao.getAllEvents()
    val allErrorLogs: Flow<List<ErrorLog>> = errorLogDao?.getAllLogs() ?: emptyFlow()
    val allSessions: Flow<List<MonitoringSession>> = sessionDao?.getAllSessions() ?: emptyFlow()
    val allNotes: Flow<List<Note>> = noteDao?.getAll() ?: emptyFlow()

    suspend fun addEvent(event: SnoreEvent): Int = snoreDao.insertEvent(event).toInt()

    /** @return false if the entry was deleted meanwhile, and stays so. */
    suspend fun updateEvent(event: SnoreEvent): Boolean = snoreDao.updateEvent(event) > 0

    /** Pass the event's [sessionId] so the session's summary and score stop counting it. */
    suspend fun deleteEventById(id: Int, sessionId: Long? = null) {
        snoreDao.deleteEvents(listOf(id))
        if (sessionId != null) sessionDao?.refreshSession(sessionId, null)
    }

    /** Their time then counts as time without snoring. In version 1, their recordings belonged to them and go too. For everything else see [Eraser]. */
    suspend fun deleteEvents(events: List<SnoreEvent>) {
        for (event in events) event.audioFilePath?.let { File(it).delete() }
        // SQLite limits the number of values in one statement
        for (part in events.chunked(500)) snoreDao.deleteEvents(part.map { it.id })
        for (id in events.mapNotNull { it.sessionId }.distinct()) sessionDao?.refreshSession(id, null)
    }

    /** Clears events and sessions; [activeSessionId] survives so the running night still saves. */
    suspend fun clearHistory(activeSessionId: Long? = null) {
        snoreDao.deleteAllEvents()
        sessionDao?.deleteSessionsExcept(activeSessionId)
        if (activeSessionId != null) sessionDao?.refreshSession(activeSessionId, null)
        traceDao?.deleteOrphans()
        noteDao?.deleteAll()
    }

    /** Writes [text] about these [times] instead of [before], or nothing if it is empty. */
    suspend fun setNote(before: List<Note>, times: LongRange, text: String) {
        noteDao?.delete(before.map { it.id })
        Note.clean(text)?.let { noteDao?.insert(listOf(Note(startMillis = times.first, endMillis = times.last, text = it))) }
    }

    suspend fun getTrace(sessionId: Long): Trace? = traceDao?.get(sessionId)?.let { TraceCodec.decode(it.data) }

    suspend fun saveTrace(sessionId: Long, trace: Trace) {
        traceDao?.save(SessionTrace(sessionId, TraceCodec.encode(trace)))
    }

    suspend fun startSession(session: MonitoringSession): Long? = sessionDao?.insertSession(session)

    suspend fun countSnores(sessionId: Long): Int = sessionDao?.getEventsForSession(sessionId).orEmpty().sumOf { it.snoreCount ?: 0 }

    suspend fun getSession(id: Long): MonitoringSession? = sessionDao?.getSession(id)

    /** Stores the running totals; also used for the final update when the session ends. */
    suspend fun updateSession(id: Long, progress: SessionProgress) {
        sessionDao?.refreshSession(id, progress)
    }

    suspend fun extendSession(id: Long, endTime: Long) {
        sessionDao?.extendSession(id, endTime)
    }

    suspend fun getAllSessions(): List<MonitoringSession> = sessionDao?.getAllSessionsOnce() ?: emptyList()

    suspend fun setTags(sessionIds: List<Long>, tags: Set<String>) {
        sessionDao?.setTags(sessionIds, NightTags.format(tags))
    }

    suspend fun deleteErrorLogById(id: Int) {
        try {
            errorLogDao?.deleteLogById(id)
        } catch (e: Exception) {
            Log.e("SnoreRepository", "Failed to delete error log", e)
        }
    }

    suspend fun clearErrorLogs() {
        try {
            errorLogDao?.deleteAllLogs()
        } catch (e: Exception) {
            Log.e("SnoreRepository", "Failed to clear error logs", e)
        }
    }
}
