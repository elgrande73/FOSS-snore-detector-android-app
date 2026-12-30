package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import androidx.room.withTransaction
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.RunningSessionStore
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Counts nights with the settings in use, see "One set of settings" in CONCEPT.md: all of them after the settings have
 * changed, and every session when it is over. So whatever the app shows comes from this one place, and nights can be
 * compared. The values of a sound never change, only what counts.
 *
 * What is counted already is left out, so this can run whenever something may be left to do.
 */
class NightCounter(private val context: Context, private val database: AppDatabase = AppDatabase.getDatabase(context)) {
    private val prefs = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)

    /**
     * Leaves out the session that is going on, and those of version 1, whose sounds are not known.
     *
     * @param finished the session that has just ended. Until it is counted, it is still the active one
     */
    suspend fun update(finished: Long? = null) = withContext(Dispatchers.IO) {
        try {
            mutex.withLock {
                moveRecordings()
                countAll(finished)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // With a full disk, for example. What is left will be counted the next time
            ErrorLogger.log(context, "NIGHTS_NOT_COUNTED", context.getString(R.string.nights_not_counted), e, component = "NightCounter")
        }
    }

    private suspend fun countAll(finished: Long?) {
        val skipped = HashSet<Long>()
        while (true) {
            // They can change while this goes on
            val config = DetectionSettings.load(prefs)
            // Also one whose process was ended, as long as Android may start it again
            val running = listOf(SnoreDetectionService.activeSessionId.value, RunningSessionStore(context).activeSession()?.rowId).filter { it != finished }
            val due = database.sessionDao().getAllSessionsOnce()
                .filter { it.usesHearingScale && it.detectionSettings != markOf(config) && it.id !in running && it.id !in skipped }.take(AT_ONCE)
            if (due.isEmpty()) return
            // Not one by one, because every change makes History work out all nights
            database.withTransaction { for ((id) in due) if (!count(id, config)) skipped += id }
        }
    }

    /** @return false if the session stays as it is, because its sounds are not known */
    private suspend fun count(id: Long, config: DetectionConfig): Boolean {
        val session = database.sessionDao().getSession(id) ?: return false
        val trace = database.traceDao().get(id)?.let { TraceCodec.decode(it.data) } ?: return false
        val before = database.sessionDao().getEventsForSession(id).sortedBy { it.timestamp }
        // They would lose their recordings
        if (before.any { it.ownFile != null }) return false

        val night = NightTrace.of(listOf(SnoreSession(before, session)), mapOf(id to trace)).with(config)
        val rest = before.toMutableList()
        val events = night.episodes.mapNotNull { episode ->
            // Whoever looks at an episode still finds it if it has become longer or shorter
            val same = rest.firstOrNull { it.timestamp <= episode.range.last && it.endMillis >= episode.range.first }?.also { rest -= it }
            // Betas before 23 did not know the sounds of an episode that began right before the app was ended
            if (episode.snores.isEmpty()) same else episode.toEvent(night, id).copy(id = same?.id ?: 0)
        }
        // SQLite limits the number of values in one statement
        for (part in rest.chunked(500)) database.snoreDao().deleteEvents(part.map { it.id })
        database.snoreDao().insertEvents(events - before.toSet())
        database.sessionDao().updateSession(
            session.copy(detectionSettings = markOf(config), isHeardByNetwork = night.isHeardByNetwork, soundCount = night.points.size).withSummary(events).withHeard(events, night.points)
        )
        database.traceDao().save(SessionTrace(id, TraceCodec.encode(Trace(trace.startMillis, night.points, trace.roomDb))))
        return true
    }

    /** In betas before 23, a recording belonged to an episode. Now it belongs to its time, so that it stays when the episodes change. */
    private suspend fun moveRecordings() {
        val events = database.snoreDao().getEventsOfBetas()
        if (events.isEmpty()) return
        val directory = SessionRecordingStore.directory(context)
        val sessions = database.sessionDao().getAllSessionsOnce().associateBy { it.id }
        val moved = events.filter { event ->
            val sound = event.ownSound()
            // What can't be moved stays where it is, until the next time
            sound == null || SessionRecordingStore.moveHere(sound.file, directory, sessions[event.sessionId]?.startTime ?: sound.startMillis, sound.startMillis, sound.endMillis - sound.startMillis)
        }
        database.snoreDao().insertEvents(moved.map { it.copy(audioFilePath = null, recordingStart = null, recordingSeconds = null) })
    }

    companion object {
        /** Raise it when [findEpisodes] finds something else in the same sounds, or if other values of an episode or a session are stored. */
        private const val RULE = 3
        private const val AT_ONCE = 40
        private val mutex = Mutex()

        /** Tells that a session is counted as a whole. While it is going on, it only has the settings, which can change. */
        fun markOf(config: DetectionConfig): String = "${config.toSnapshot()};rule=$RULE"
    }
}

/** For the database, with the values of its snores in [night]. */
fun HeardEpisode.toEvent(night: NightTrace, sessionId: Long): SnoreEvent {
    val levels = snores.map(night::level)
    return SnoreEvent(
        timestamp = range.first,
        durationSeconds = (range.last - range.first) / 1000.0,
        maxDb = levels.average().toFloat(),
        sessionId = sessionId,
        peakDb = levels.max(),
        aboveRoomDb = snores.map { it.loudness }.average().toFloat(),
        likeness = snores.map { it.likeness }.average().toFloat(),
        snoreCount = snores.size
    )
}
