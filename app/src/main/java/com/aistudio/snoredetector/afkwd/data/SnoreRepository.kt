package com.aistudio.snoredetector.afkwd.data

import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.io.File

/**
 * Repository Pattern separating data layers from VM & Service logic.
 */
class SnoreRepository(
    private val snoreDao: SnoreDao,
    private val errorLogDao: ErrorLogDao? = null,
    private val sessionDao: SessionDao? = null,
    private val nearMissDao: NearMissDao? = null,
    private val traceDao: TraceDao? = null
) {

    val allEvents: Flow<List<SnoreEvent>> = snoreDao.getAllEvents()
    val allErrorLogs: Flow<List<ErrorLog>> = errorLogDao?.getAllLogs() ?: emptyFlow()
    val allSessions: Flow<List<MonitoringSession>> = sessionDao?.getAllSessions() ?: emptyFlow()
    val allNearMisses: Flow<List<NearMiss>> = nearMissDao?.getAll() ?: emptyFlow()

    /** Adds [event], or replaces the entry with the same ID. */
    suspend fun saveEvent(event: SnoreEvent): Long = snoreDao.insertEvent(event)

    /** Pass the event's [sessionId] so the session's summary and score stop counting it. */
    suspend fun deleteEventById(id: Int, sessionId: Long? = null) {
        snoreDao.deleteEventById(id)
        if (sessionId != null) sessionDao?.refreshSession(sessionId, null)
    }

    /** Clears events and sessions; [activeSessionId] survives so the running night still saves. */
    suspend fun clearHistory(activeSessionId: Long? = null) {
        snoreDao.deleteAllEvents()
        nearMissDao?.deleteAll()
        sessionDao?.deleteSessionsExcept(activeSessionId)
        if (activeSessionId != null) sessionDao?.refreshSession(activeSessionId, null)
        traceDao?.deleteOrphans()
    }

    /** Deletes a session with everything that belongs to it. */
    suspend fun deleteSession(id: Long) {
        for (event in sessionDao?.getEventsForSession(id).orEmpty()) {
            event.audioFilePath?.let { File(it).delete() }
            snoreDao.deleteEventById(event.id)
        }
        sessionDao?.deleteSessionById(id)
        traceDao?.deleteOrphans()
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

    suspend fun getAllSessions(): List<MonitoringSession> = sessionDao?.getAllSessionsOnce() ?: emptyList()

    suspend fun setTags(sessionIds: List<Long>, tags: Set<String>) {
        sessionDao?.setTags(sessionIds, NightTags.format(tags))
    }

    /** Saves [nearMiss] and drops the oldest unreviewed ones, with their clips, beyond [MAX_UNREVIEWED_NEAR_MISSES]. */
    suspend fun insertNearMiss(nearMiss: NearMiss) {
        val dao = nearMissDao ?: return
        dao.insert(nearMiss)
        dao.getSurplus(MAX_UNREVIEWED_NEAR_MISSES).forEach { deleteNearMiss(it) }
    }

    suspend fun labelNearMiss(id: Long, label: NearMissLabel?) {
        nearMissDao?.setLabel(id, label?.name)
    }

    suspend fun deleteNearMiss(nearMiss: NearMiss) {
        nearMiss.audioFilePath?.let { File(it).delete() }
        nearMissDao?.deleteById(nearMiss.id)
    }

    suspend fun insertErrorLog(log: ErrorLog): Long {
        return try {
            errorLogDao?.insertLog(log) ?: -1L
        } catch (e: Exception) {
            Log.e("SnoreRepository", "Failed to insert error log", e)
            -1L
        }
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

    companion object {
        const val MAX_UNREVIEWED_NEAR_MISSES = 200
    }
}
