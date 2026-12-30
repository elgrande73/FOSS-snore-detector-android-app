package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import java.io.File
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @param used by all recordings, @param backups by those that a backup has, for each choice */
data class RecordingSpace(val used: Long = 0, val backups: Map<BackupContent, Long> = emptyMap(), val free: Long = 0)

/** How long recordings are kept. Entries and their values always stay. */
enum class KeepRecordings(val days: Int?) {
    WEEK(7), MONTH(30), QUARTER(90), ALWAYS(null)
}

/**
 * Keeps recordings from filling the phone: those of episodes and of whole nights stay for the time that
 * the user has chosen. An hour takes 15 MB. The episodes of two real nights, one with little and one
 * with a lot of snoring, took 16 and 78 MB per 8 hours, and a whole night takes 120 MB.
 */
class ClipStorage(context: Context, private val snoreDao: SnoreDao, private val sessionDao: SessionDao) {
    private val prefs: SharedPreferences = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val directory = SessionRecordingStore.directory(context)

    /** Only the recordings of version 1, which belong to an episode. */
    private val folder = File(context.filesDir, "snore_clips")

    /**
     * Null until [chooseDefault] has run. New users start with a month. Somebody who already has
     * older recordings keeps them until they choose otherwise.
     */
    val keep: KeepRecordings?
        get() = prefs.getString(KEY, null)?.let { name -> KeepRecordings.entries.firstOrNull { it.name == name } }

    fun setKeep(value: KeepRecordings) = prefs.edit { putString(KEY, value.name) }

    suspend fun chooseDefault(now: Long = System.currentTimeMillis()) {
        if (keep == null) setKeep(if (countOlder(KeepRecordings.MONTH, now) > 0) KeepRecordings.ALWAYS else KeepRecordings.MONTH)
    }

    /** How many recordings [keep] would delete right now. */
    suspend fun countOlder(keep: KeepRecordings, now: Long = System.currentTimeMillis()): Int =
        limit(keep, now)?.let { snoreDao.getRecordedBefore(it).size + recordingsBefore(it).sumOf { recording -> if (recording.isWhole) 1 else recording.parts.size } } ?: 0

    /** Deletes what is older than the user wants to keep. */
    suspend fun deleteOld(now: Long = System.currentTimeMillis()) {
        val limit = limit(keep ?: return, now) ?: return
        delete(snoreDao.getRecordedBefore(limit))
        recordingsBefore(limit).forEach { SessionRecordingStore.delete(directory, it) }
    }

    private suspend fun recordingsBefore(limit: Long): List<SessionRecording> =
        withContext(Dispatchers.IO) { SessionRecordingStore.list(directory).filter { it.endTimeMillis < limit } }

    /**
     * Deletes recordings that nothing in the history refers to, for example those of the near misses of
     * early betas or of an interrupted restore. Compares names, because the folder of an app can move.
     * Leaves out new files, which may just be waiting for their entry.
     */
    suspend fun deleteOrphans(now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val known = snoreDao.getRecordingPaths().mapTo(HashSet()) { File(it).name }
        folder.walkBottomUp().filter { it.isFile && it.name !in known && now - it.lastModified() > MILLIS_PER_DAY }.forEach { it.delete() }
        val sessions = sessionDao.getAllSessionsOnce()
        val events = snoreDao.getAllEventsOnce()
        fun isKnown(recording: SessionRecording) = sessions.any { SessionRecordingStore.isOf(it, recording) } ||
            events.any { it.timestamp < recording.endTimeMillis && it.endMillis > recording.startTimeMillis }
        // The app can have been ended in the middle of it, see [Eraser]
        SessionRecordingStore.cutOut(directory, sessions.flatMap { SessionGap.decode(it.gaps) }.filter { it.reason == Gap.DELETED }.map { it.startMillis..it.endMillis })
        SessionRecordingStore.list(directory).filter { now - it.endTimeMillis > MILLIS_PER_DAY && !isKnown(it) }.forEach { SessionRecordingStore.delete(directory, it) }
        SessionRecordingStore.deleteLeftovers(directory, before = now - MILLIS_PER_DAY)
    }

    /** Everything that is due. A full or broken disk must not stop the app because of it. */
    suspend fun cleanUp() = try {
        chooseDefault()
        deleteOld()
        deleteOrphans()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("ClipStorage", "Could not clean up the recordings", e)
    }

    fun usedBytes(): Long = folder.walkBottomUp().sumOf { if (it.isFile) it.length() else 0L } + SessionRecordingStore.list(directory).sumOf { it.sizeBytes }

    /** How much the recordings take in a backup, see [BackupManager.writeBackup]. */
    suspend fun backupBytes(): Map<BackupContent, Long> {
        val (nights, episodes) = SessionRecordingStore.list(directory).partition { it.isWhole }
        val events = snoreDao.getAllEventsOnce()
        val own = events.mapNotNull { it.ownFile }.distinct().sumOf { it.length() } + episodes.sumOf { it.sizeBytes }
        val bytesPerMilli = nights.flatMap { it.parts }.associate { it.file to it.file.length().toDouble() / maxOf(1L, it.endMillis - it.startMillis) }
        val cutOut = events.sumOf { event -> event.soundIn(nights)?.parts.orEmpty().sumOf { (it.endMillis - it.startMillis) * (bytesPerMilli[it.file] ?: 0.0) } }
        return mapOf(BackupContent.NO_RECORDINGS to 0, BackupContent.EPISODES to own + cutOut.roundToLong(), BackupContent.EVERYTHING to own + nights.sumOf { it.sizeBytes })
    }

    private fun limit(keep: KeepRecordings, now: Long): Long? = keep.days?.let { now - it * MILLIS_PER_DAY }

    private suspend fun delete(events: List<SnoreEvent>) = withContext(Dispatchers.IO) {
        // SQLite limits the number of values in one statement
        for (part in events.chunked(500)) {
            snoreDao.removeRecordings(part.map { it.id })
            part.forEach { event -> event.audioFilePath?.let { File(it).delete() } }
        }
    }

    companion object {
        const val KEY = "keepRecordings"
        private const val MILLIS_PER_DAY = 86_400_000L
    }
}
