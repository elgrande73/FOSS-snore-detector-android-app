package com.aistudio.snoredetector.afkwd.schedule

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.BackupContent
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/** What the Settings card shows about automatic backups. [folder] is null while they are off. */
data class WeeklyBackupState(
    val folder: Uri? = null,
    val content: BackupContent = BackupContent.EPISODES,
    val lastSuccessMillis: Long = 0L,
    val lastError: String? = null
)

/**
 * Saves a backup once a week to a folder the user picked. A job checks every day whether one is due,
 * so a phone that was off, or a folder that was unavailable, only delays the backup by a day.
 *
 * Only backups this feature created are ever deleted, and only once [KEEP] newer ones exist.
 * These settings stay out of the backup itself: folder access can't be moved to another phone.
 */
object WeeklyBackup {
    private const val TAG = "WeeklyBackup"
    private const val JOB_ID = 4201
    private const val KEY_FOLDER = "weeklyBackupFolder"
    private const val KEY_CONTENT = "weeklyBackupContent"

    /** Up to beta 21 there was only a switch. */
    private const val KEY_RECORDINGS = "weeklyBackupIncludeRecordings"
    private const val KEY_LAST_SUCCESS = "weeklyBackupLastSuccess"
    private const val KEY_LAST_ERROR = "weeklyBackupLastError"
    private const val KEY_FILES = "weeklyBackupFiles"
    const val KEEP = 4
    private const val FOLDER_ACCESS =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    // An hour short of a week, because the daily check does not run at exactly the same time
    private val INTERVAL_MS = TimeUnit.DAYS.toMillis(7) - TimeUnit.HOURS.toMillis(1)

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun state(context: Context): WeeklyBackupState = prefs(context).let {
        WeeklyBackupState(
            folder = it.getString(KEY_FOLDER, null)?.let(Uri::parse),
            content = BackupContent.entries.firstOrNull { content -> content.name == it.getString(KEY_CONTENT, null) }
                ?: if (it.getBoolean(KEY_RECORDINGS, true)) BackupContent.EPISODES else BackupContent.NO_RECORDINGS,
            lastSuccessMillis = it.getLong(KEY_LAST_SUCCESS, 0L),
            lastError = it.getString(KEY_LAST_ERROR, null)
        )
    }

    fun isDue(state: WeeklyBackupState, now: Long): Boolean =
        state.folder != null && (now - state.lastSuccessMillis >= INTERVAL_MS || now < state.lastSuccessMillis)

    /** Turns the weekly backup on with [folder] from the system folder picker. */
    fun enable(context: Context, folder: Uri) {
        context.contentResolver.takePersistableUriPermission(folder, FOLDER_ACCESS)
        val old = state(context).folder
        prefs(context).edit()
            .putString(KEY_FOLDER, folder.toString())
            .remove(KEY_LAST_SUCCESS)
            .remove(KEY_LAST_ERROR)
            .remove(KEY_FILES) // files in the old folder are the user's now
            .apply()
        if (old != null && old != folder) releaseAccess(context, old)
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, WeeklyBackupJob::class.java))
            .setPeriodic(TimeUnit.DAYS.toMillis(1))
            .setPersisted(true)
            .build()
        (context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).schedule(job)
    }

    /** Turns the weekly backup off. Existing backup files stay where they are. */
    fun disable(context: Context) {
        (context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(JOB_ID)
        state(context).folder?.let { releaseAccess(context, it) }
        prefs(context).edit()
            .remove(KEY_FOLDER).remove(KEY_LAST_SUCCESS).remove(KEY_LAST_ERROR).remove(KEY_FILES)
            .apply()
    }

    fun setContent(context: Context, content: BackupContent) =
        prefs(context).edit().putString(KEY_CONTENT, content.name).remove(KEY_RECORDINGS).apply()

    private fun releaseAccess(context: Context, folder: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(folder, FOLDER_ACCESS)
        } catch (e: SecurityException) {
            Log.w(TAG, "Folder access was already gone: ${e.message}")
        }
    }

    /** Saves a backup now. Returns null on success, else what went wrong. */
    suspend fun run(context: Context, now: Long = System.currentTimeMillis()): String? {
        val state = state(context)
        val folder = state.folder ?: return context.getString(R.string.no_backup_folder)
        val resolver = context.contentResolver
        var file: Uri? = null
        val error = try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            val name = "SnoreDetector_Weekly_${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))}.zip"
            file = DocumentsContract.createDocument(resolver, parent, "application/zip", name)
            if (file == null) {
                context.getString(R.string.backup_folder_gone)
            } else {
                val result = BackupManager.exportBackupToUri(context, file, state.content)
                if (result.success) null else result.errorMessage ?: context.getString(R.string.backup_not_written)
            }
        } catch (e: CancellationException) {
            // Android gives a job ten minutes, and whole nights can take longer on a slow card
            file?.let { BackupManager.deleteDocument(context, it) }
            prefs(context).edit().putString(KEY_LAST_ERROR, context.getString(R.string.backup_interrupted)).apply()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Weekly backup failed", e)
            context.getString(R.string.backup_folder_gone)
        }

        if (error != null) {
            file?.let { BackupManager.deleteDocument(context, it) } // never leave half a backup that looks complete
            prefs(context).edit().putString(KEY_LAST_ERROR, error).apply()
            return error
        }
        val files = listOf(file.toString()) +
            prefs(context).getString(KEY_FILES, null)?.lines().orEmpty().filter { it.isNotEmpty() }
        files.drop(KEEP).forEach { BackupManager.deleteDocument(context, Uri.parse(it)) }
        prefs(context).edit()
            .putLong(KEY_LAST_SUCCESS, now)
            .remove(KEY_LAST_ERROR)
            .putString(KEY_FILES, files.take(KEEP).joinToString("\n"))
            .apply()
        return null
    }

}

/** The daily check. Leaves the phone alone while monitoring runs; the next day's check catches up. */
class WeeklyBackupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        val state = WeeklyBackup.state(this)
        if (SnoreDetectionService.isServiceRunning.value || !WeeklyBackup.isDue(state, System.currentTimeMillis())) return false
        scope.launch {
            val error = WeeklyBackup.run(applicationContext)
            // Once per problem, not once per day
            if (error != null && error != state.lastError) {
                ErrorLogger.log(
                    context = applicationContext,
                    errorType = "BACKUP_ERROR",
                    message = getString(R.string.weekly_backup_failed, error),
                    component = "WeeklyBackup"
                )
            }
            jobFinished(params, false)
        }
        return true
    }

    /** Only ends what is going on, because Android can start the next job in the same service. */
    override fun onStopJob(params: JobParameters): Boolean {
        scope.coroutineContext.cancelChildren()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
