package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** How long recordings of snoring are kept. Entries and their values always stay. */
enum class KeepRecordings(val days: Int?) {
    WEEK(7), MONTH(30), QUARTER(90), ALWAYS(null)
}

/**
 * Keeps the recordings of snoring episodes from filling the phone: only the loudest of each night,
 * and only for the time the user has chosen. One recording takes 0.4 MB and a loud sleeper has up to
 * a hundred episodes a night, so without this it could be a gigabyte a month.
 */
class ClipStorage(context: Context, private val snoreDao: SnoreDao) {
    private val prefs: SharedPreferences = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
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
        limit(keep, now)?.let { snoreDao.getRecordedBefore(it).size } ?: 0

    /** Deletes what is older than the user wants to keep. */
    suspend fun deleteOld(now: Long = System.currentTimeMillis()) {
        limit(keep ?: return, now)?.let { delete(snoreDao.getRecordedBefore(it)) }
    }

    /** Leaves only the loudest recordings of a session that is over. */
    suspend fun thinOut(sessionId: Long) =
        delete(snoreDao.getRecorded(sessionId).sortedByDescending { it.loudestDb }.drop(KEPT_PER_NIGHT))

    /**
     * Deletes recordings that no entry refers to, for example those of the near misses of early betas
     * or of an interrupted restore. Compares names, because the folder of an app can move. Leaves out
     * new files, which may just be waiting for their entry.
     */
    suspend fun deleteOrphans(now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val known = snoreDao.getRecordingPaths().mapTo(HashSet()) { File(it).name }
        folder.walkBottomUp().filter { it.isFile && it.name !in known && now - it.lastModified() > MILLIS_PER_DAY }.forEach { it.delete() }
    }

    /** Everything that is due. A full or broken disk must not stop the app because of it. */
    suspend fun cleanUp(finishedSession: Long? = null) = try {
        chooseDefault()
        if (finishedSession != null) thinOut(finishedSession)
        deleteOld()
        deleteOrphans()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("ClipStorage", "Could not clean up the recordings", e)
    }

    fun usedBytes(): Long = folder.listFiles()?.sumOf { it.length() } ?: 0L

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
        const val KEPT_PER_NIGHT = 30
        private const val MILLIS_PER_DAY = 86_400_000L
    }
}
