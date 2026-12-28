package com.aistudio.snoredetector.afkwd.data

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Part of the v7 -> v8 migration: finds out when the older sessions of 2.0 could not listen, and
 * works out their values again, so that the entries of every night add up. From beta 7 on, their traces
 * know it to the minute. A session whose process was ended can also have episodes that its row does not
 * know about.
 */
internal object GapBackfill {
    fun run(db: SupportSQLiteDatabase) {
        val sessions = ArrayList<MonitoringSession>()
        db.query("SELECT id, startTime, endTime, monitoredMinutes FROM monitoring_sessions WHERE isBackfilled = 0").use { cursor ->
            while (cursor.moveToNext()) sessions += MonitoringSession(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2), cursor.getDouble(3))
        }
        for (session in sessions) {
            val gaps = SessionGap.encode(findGaps(session, readTrace(db, session.id)))
            val values = with(session.copy(gaps = gaps).withSummary(readEvents(db, session.id))) {
                linkedMapOf<String, Any?>(
                    "gaps" to gaps, "monitoredMinutes" to monitoredMinutes, "mediaGapMinutes" to mediaGapMinutes, "microphoneGapMinutes" to microphoneGapMinutes,
                    "snoreEventCount" to snoreEventCount, "totalSnoreMinutes" to totalSnoreMinutes, "longestEpisodeSeconds" to longestEpisodeSeconds,
                    "avgPeakDb" to avgPeakDb, "maxPeakDb" to maxPeakDb, "aboveRoomDb" to aboveRoomDb
                )
            }
            db.execSQL("UPDATE monitoring_sessions SET ${values.keys.joinToString { "$it = ?" }} WHERE id = ?", (values.values + session.id).toTypedArray())
        }
    }

    private fun findGaps(session: MonitoringSession, trace: Trace?): List<SessionGap> {
        if (trace != null) return trace.gaps().map { (range, reason) -> SessionGap(maxOf(range.first, session.startTime), minOf(range.last, session.endTime), reason) }
            .filter { it.endMillis - it.startMillis >= SessionGap.SHORTEST_MILLIS }
        // Without a trace only the length is known. It has to be somewhere
        val missing = session.endTime - session.startTime - (session.monitoredMinutes * 60_000).toLong()
        return if (missing < SessionGap.SHORTEST_MILLIS) emptyList() else listOf(SessionGap(session.endTime - missing, session.endTime, Gap.MICROPHONE))
    }

    private fun readTrace(db: SupportSQLiteDatabase, sessionId: Long): Trace? =
        db.query("SELECT data FROM session_traces WHERE sessionId = ?", arrayOf<Any>(sessionId)).use { if (it.moveToFirst()) TraceCodec.decode(it.getBlob(0)) else null }

    private fun readEvents(db: SupportSQLiteDatabase, sessionId: Long): List<SnoreEvent> {
        val events = ArrayList<SnoreEvent>()
        db.query("SELECT timestamp, durationSeconds, maxDb, maxRms, peakDb, aboveRoomDb, snoringSeconds FROM snore_events WHERE sessionId = ?", arrayOf<Any>(sessionId)).use {
            while (it.moveToNext()) events += SnoreEvent(
                timestamp = it.getLong(0), durationSeconds = it.getDouble(1), maxDb = it.getFloat(2), maxRms = it.getFloat(3),
                peakDb = if (it.isNull(4)) null else it.getFloat(4),
                aboveRoomDb = if (it.isNull(5)) null else it.getFloat(5),
                snoringSeconds = if (it.isNull(6)) null else it.getDouble(6)
            )
        }
        return events
    }
}
