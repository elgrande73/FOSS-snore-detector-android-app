package com.aistudio.snoredetector.afkwd.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.annotation.StringRes
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.aistudio.snoredetector.afkwd.BuildConfig
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord
import com.aistudio.snoredetector.afkwd.schedule.AutoStopMode
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** What a backup has of the recordings. */
enum class BackupContent {
    NO_RECORDINGS,

    /** What can be heard of all episodes, whatever the recording mode is. */
    EPISODES,

    /** Whole nights too, which are several times as large. */
    EVERYTHING
}

/** Outcome of a full backup or restore. [errorMessage] is ready to show to the user. */
data class BackupResult(
    val success: Boolean,
    val eventCount: Int = 0,
    val recordingCount: Int = 0,
    val errorMessage: String? = null
)

/** Rejection with a user-facing reason. */
private class BackupException(@param:StringRes val text: Int) : Exception()

/**
 * Full backup and restore of the snoring history, error logs, settings and, optionally, the
 * recordings, as a single ZIP file. Unlike [AudioExportManager], whose output is meant for reading
 * elsewhere, a file written here can be restored by this app.
 *
 * With [BackupContent.EPISODES], the episodes are cut out of whole nights. With [BackupContent.EVERYTHING] that isn't
 * needed, because the whole night is there.
 *
 * ZIP layout: `database.db`, `nights/<recording>/<part>.aac` (or `.wav`) as in [SessionRecordingStore],
 * `audio/<clip>.wav` for the recordings of version 1, then `backup.json` (settings and metadata). The manifest comes
 * last so that a file cut short while saving has none and is refused. In a backup of a beta before 23, all episodes
 * have a clip in `audio`. After restoring one, [NightCounter] moves them.
 *
 * Restore validates everything and migrates a copy of the database first. Existing data is only
 * replaced by one Room transaction once all of that has passed, so a bad file changes nothing.
 * Restored clips stay in a new folder inside `snore_clips`, and that transaction switches the
 * database over to them, so an interrupted restore leaves unused files, not broken history. The other recordings
 * are found by their times. They are moved to where they belong right after that transaction.
 */
object BackupManager {

    private const val TAG = "BackupManager"

    const val PREFERENCES_NAME = "snore_detector_preferences"

    // A weekly backup can come due while the user makes or restores one; both use the same temporary files
    private val mutex = Mutex()

    private val _isRestoring = MutableStateFlow(false)
    /** Nothing may be monitored meanwhile, because the history with the new night in it would be replaced. */
    val isRestoring = _isRestoring.asStateFlow()

    /** How long a night that has just been stopped may take until all of it is stored. */
    private const val MAX_CLOSING_MILLIS = 30_000L

    private const val FORMAT_VERSION = 2
    private const val APP_ID = "snore-detector"
    private const val MANIFEST_ENTRY = "backup.json"
    private const val DATABASE_ENTRY = "database.db"
    private const val AUDIO_PREFIX = "audio/"
    private const val NIGHTS_PREFIX = "nights/"
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val CLIPS_DIR = "snore_clips"
    private const val SNAPSHOT_DB_NAME = "backup_snapshot.db"
    private const val RESTORE_DB_NAME = "backup_restore.db"
    private val SAFE_CLIP_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*\\.(wav|aac)")
    private val SAFE_NIGHT_NAME = Regex("(session|episodes)_[0-9]+(\\.wav|/[0-9]+(-[0-9]+)?\\.(wav|aac))")

    // Every setting that belongs in a backup must be listed here, because restoring only accepts
    // these keys with these types: a wrong type in SharedPreferences would crash the app at start.
    // Left out on purpose: the selected microphone, whose ID only means something on one device, and
    // automation control, which opens the app to other apps and so is only ever switched on by hand.
    private val BOOLEAN_SETTINGS = listOf(
        RecordingMode.OLDER_EPISODES, RecordingMode.OLDER_NIGHTS, "notifyOnSnore", MonitorControl.PAUSE_FOR_MEDIA, "dynamicColor",
        ScheduleSettings.KEY_START_ENABLED, ScheduleSettings.KEY_STOP_ENABLED
    ) + Details.entries.map { it.key }
    private val FLOAT_SETTINGS = listOf(DetectionSettings.MIN_LOUDNESS, DetectionSettings.MIN_LIKENESS)
    private val INT_SETTINGS = mapOf(
        DetectionSettings.MIN_SERIES to DetectionSettings.SERIES_RANGE,
        DetectionSettings.MAX_BREAK to DetectionSettings.BREAKS.first()..DetectionSettings.BREAKS.last(),
        ScheduleSettings.KEY_START_MINUTE to (0 until 24 * 60),
        ScheduleSettings.KEY_STOP_MINUTE to (0 until 24 * 60),
        ScheduleSettings.KEY_STOP_DURATION to
            ScheduleSettings.MIN_STOP_DURATION_MINUTES..ScheduleSettings.MAX_STOP_DURATION_MINUTES
    )
    private const val THEME_SETTING = "themeMode"
    const val SHORTCUT_SETTING = "monitoringShortcut"
    private val ENUM_SETTINGS = mapOf(
        THEME_SETTING to ThemeMode.entries.map { it.name },
        ScheduleSettings.KEY_STOP_MODE to AutoStopMode.entries.map { it.name },
        ClipStorage.KEY to KeepRecordings.entries.map { it.name },
        RecordingMode.KEY to RecordingMode.entries.map { it.name },
        HistoryView.KEY to HistoryView.entries.map { it.name },
        DetectionSettings.LISTENER to Listener.entries.map { it.name }
    )
    private const val DAYS_SETTING = ScheduleSettings.KEY_START_DAYS

    /** Writes a backup to a user-chosen Document Uri (Storage Access Framework). */
    suspend fun exportBackupToUri(
        context: Context,
        destinationUri: Uri,
        content: BackupContent,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): BackupResult {
        var isIncomplete = false
        return try {
            val output = context.contentResolver.openOutputStream(destinationUri, "wt")
                ?: return BackupResult(false, errorMessage = context.getString(R.string.backup_not_written))
            isIncomplete = true
            output.use {
                mutex.withLock { writeBackup(context, AppDatabase.getDatabase(context), preferences(context), it, content, onProgress) }
            }.also { isIncomplete = false }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Backup failed", e)
            BackupResult(false, errorMessage = context.getString(if (e.isNoSpace()) R.string.backup_no_space_there else R.string.backup_not_written))
        } finally {
            // Nobody should take it for a backup, and it can be large
            if (isIncomplete) deleteDocument(context, destinationUri)
        }
    }

    fun deleteDocument(context: Context, file: Uri) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, file)
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete $file: ${e.message}") // the user may have moved it
        }
    }

    /** Whether something failed because the phone or the card is full. Files have no exception of their own for that. */
    private fun Throwable.isNoSpace() = this is SQLiteFullException || "No space left on device" in message.orEmpty()

    /** Restores a backup from a user-chosen Document Uri, replacing the current data if it is valid. */
    suspend fun restoreBackupFromUri(
        context: Context,
        sourceUri: Uri,
        onProgress: ((bytes: Long) -> Unit)? = null
    ): BackupResult {
        // First this and then the question, while the service does it the other way round. So one of them always notices
        _isRestoring.value = true
        return try {
            withTimeoutOrNull(MAX_CLOSING_MILLIS) { SnoreDetectionService.activeSessionId.first { it == null || SnoreDetectionService.isServiceRunning.value } }
            if (SnoreDetectionService.isServiceRunning.value) return BackupResult(false, errorMessage = context.getString(R.string.restore_stop_first))
            val input = context.contentResolver.openInputStream(sourceUri)
                ?: return BackupResult(false, errorMessage = context.getString(R.string.backup_unreadable))
            input.use {
                mutex.withLock { restoreBackup(context, AppDatabase.getDatabase(context), preferences(context), it, onProgress) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Restore failed", e)
            BackupResult(false, errorMessage = context.getString(R.string.backup_unreadable))
        } finally {
            _isRestoring.value = false
        }
    }

    private fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    /**
     * Writes the ZIP to [output]. Throws on I/O errors; the caller owns [output].
     *
     * @param onProgress with the number of a file with sound and how many there are
     */
    suspend fun writeBackup(
        context: Context,
        database: AppDatabase,
        prefs: SharedPreferences,
        output: OutputStream,
        content: BackupContent,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): BackupResult {
        val directory = SessionRecordingStore.directory(context)
        var eventCount = 0
        var clipCount = 0
        var partCount = 0

        try {
            val events = writeSnapshotDatabase(context, database)
            eventCount = events.size
            val sounds = soundsFor(content, events, directory)

            val zipOut = ZipOutputStream(output)
            zipOut.putNextEntry(ZipEntry(DATABASE_ENTRY))
            FileInputStream(context.getDatabasePath(SNAPSHOT_DB_NAME)).use { it.copyTo(zipOut) }
            zipOut.closeEntry()

            // Sound can't be made smaller again, and trying it would take minutes for whole nights
            zipOut.setLevel(Deflater.NO_COMPRESSION)
            sounds.forEachIndexed { index, sound ->
                currentCoroutineContext().ensureActive()
                onProgress?.invoke(index + 1, sounds.size)
                val parts = sound.parts.map { it.whereItIs(directory) ?: return@forEachIndexed }
                zipOut.putNextEntry(ZipEntry(sound.name))
                if (sound.isCutOut) SoundFile.join(parts, zipOut) else FileInputStream(parts.single().file).use { it.copyTo(zipOut) }
                zipOut.closeEntry()
                if (sound.name.startsWith(AUDIO_PREFIX)) clipCount++ else partCount++
            }

            val manifest = JSONObject()
                .put("app", APP_ID)
                .put("formatVersion", FORMAT_VERSION)
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("createdAt", System.currentTimeMillis())
                .put("eventCount", eventCount)
                .put("recordingCount", clipCount)
                .put("nightPartCount", partCount)
                .put("settings", settingsToJson(prefs))
            zipOut.setLevel(Deflater.DEFAULT_COMPRESSION)
            zipOut.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zipOut.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zipOut.closeEntry()
            zipOut.finish()
            zipOut.flush()
        } finally {
            context.deleteDatabase(SNAPSHOT_DB_NAME)
        }
        return BackupResult(true, eventCount, clipCount + partCount)
    }

    /** @param name in the ZIP, @param isCutOut out of the recording of a whole night */
    private class SoundInBackup(val name: String, val parts: List<SoundPart>, val isCutOut: Boolean = false)

    private fun soundsFor(content: BackupContent, events: List<SnoreEvent>, directory: File): List<SoundInBackup> {
        if (content == BackupContent.NO_RECORDINGS) return emptyList()
        val recordings = SessionRecordingStore.list(directory)
        val (nights, episodes) = recordings.partition { it.isWhole }
        val clips = events.filter { it.audioFilePath != null }.mapNotNull { it.ownSound() }.distinctBy { it.file.name }.map { SoundInBackup(AUDIO_PREFIX + it.file.name, listOf(it)) }
        val files = (if (content == BackupContent.EVERYTHING) recordings else episodes).flatMap { it.parts }
            .map { SoundInBackup(NIGHTS_PREFIX + it.file.relativeTo(directory).invariantSeparatorsPath, listOf(it)) }
        if (content == BackupContent.EVERYTHING) return clips + files
        val cutOut = nights.flatMap { night ->
            val folder = SessionRecordingStore.newRecording(directory, night.startTimeMillis, isWhole = false).name
            events.filter { it.timestamp < night.endTimeMillis && it.endMillis > night.startTimeMillis }.mapNotNull { it.soundIn(listOf(night)) }
                .map { SoundInBackup("$NIGHTS_PREFIX$folder/${SessionRecordingStore.partName(it)}", it.parts, isCutOut = true) }
        }
        return (clips + files + cutOut).distinctBy { it.name }
    }

    /** While monitoring, the file that is being written gets another name when it is full. Null if it was deleted. */
    private fun SoundPart.whereItIs(directory: File): SoundPart? = if (file.exists()) this else
        SessionRecordingStore.list(directory).filter { it.isWhole == isOfWholeNight }.flatMap { it.parts }.firstOrNull { it.startMillis == fileStartMillis }?.let { copy(file = it.file) }

    /**
     * Copies the rows into a separate database rather than copying the live file, which in WAL mode
     * may be missing recent writes and may change while being read during a running detection.
     *
     * Everything is read in one go. Otherwise the episodes of a night and its sounds could be from before and after
     * [NightCounter] has counted it, and would not fit together.
     *
     * @return the episodes that are in it
     */
    private suspend fun writeSnapshotDatabase(context: Context, database: AppDatabase): List<SnoreEvent> {
        context.deleteDatabase(SNAPSHOT_DB_NAME)
        val snapshot = stagingDatabase(context, SNAPSHOT_DB_NAME)
        try {
            snapshot.openHelper.writableDatabase // creates the file even when there are no rows
            return database.withTransaction {
                val events = database.snoreDao().getAllEventsOnce()
                val sessions = database.sessionDao().getAllSessionsOnce()
                snapshot.withTransaction {
                    events.forEach { snapshot.snoreDao().insertEvent(it) }
                    database.errorLogDao().getAllLogsOnce().forEach { snapshot.errorLogDao().insertLog(it) }
                    sessions.forEach { snapshot.sessionDao().insertSession(it) }
                    copyTraces(sessions, database, snapshot)
                    snapshot.noteDao().insert(database.noteDao().getAllOnce())
                }
                events
            }
        } finally {
            snapshot.close()
        }
    }

    /** One at a time, because a year of them would not fit into memory. */
    private suspend fun copyTraces(sessions: List<MonitoringSession>, from: AppDatabase, to: AppDatabase) {
        for (session in sessions) from.traceDao().get(session.id)?.let { to.traceDao().save(it) }
    }

    private fun stagingDatabase(context: Context, name: String): AppDatabase =
        Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()

    /**
     * Validates the backup in [input] and, only if all of it is good, replaces the current history,
     * error logs, recordings and settings with it. Returns a failed result for an invalid file.
     */
    suspend fun restoreBackup(
        context: Context,
        database: AppDatabase,
        prefs: SharedPreferences,
        input: InputStream,
        onProgress: ((bytes: Long) -> Unit)? = null,
        freeBytes: () -> Long = { context.filesDir.usableSpace }
    ): BackupResult {
        val clipsDir = File(context.filesDir, CLIPS_DIR)
        // Listed now so that only these are removed later, never a clip that appears meanwhile.
        val previousClips = clipsDir.listFiles()?.toList().orEmpty()
        val stagingDir = File(clipsDir, "restore_${System.currentTimeMillis()}")
        // Where the nights belong, so that they only have to be renamed
        val nights = SessionRecordingStore.directory(context)
        val stagedNights = File(nights, stagingDir.name)
        val stagedDb = context.getDatabasePath(RESTORE_DB_NAME)
        var committed = false

        try {
            context.deleteDatabase(RESTORE_DB_NAME)
            stagedDb.parentFile?.mkdirs()

            val manifest = parseManifest(extractBackup(input, stagedDb, stagingDir, stagedNights, freeBytes, onProgress))
            val settings = parseSettings(manifest)
            val clipCount = stagingDir.list()?.size ?: 0
            val partCount = stagedNights.walk().count { it.isFile }
            if (manifest.getInt("recordingCount") != clipCount || manifest.optInt("nightPartCount") != partCount) {
                throw BackupException(R.string.backup_misses_recordings)
            }

            checkDatabaseFile(stagedDb, database.openHelper.readableDatabase.version)
            val staged = stagingDatabase(context, RESTORE_DB_NAME)
            val events: List<SnoreEvent>
            try {
                events = staged.snoreDao().getAllEventsOnce()
                val logs = staged.errorLogDao().getAllLogsOnce()
                val sessions = staged.sessionDao().getAllSessionsOnce()
                if (manifest.getInt("eventCount") != events.size) {
                    throw BackupException(R.string.backup_misses_entries)
                }

                // Paths in the file come from another install, or from anywhere if it was tampered with,
                // so the only ones kept are those of clips that were just extracted.
                fun restoredPath(path: String?) =
                    path?.let { File(stagingDir, File(it).name) }?.takeIf { it.isFile }?.absolutePath
                val restoredEvents = events.map { it.copy(audioFilePath = restoredPath(it.audioFilePath)) }

                // From here on, all of it happens, also if the user leaves the app
                withContext(NonCancellable) {
                    database.withTransaction {
                        database.snoreDao().deleteAllEvents()
                        database.errorLogDao().deleteAllLogs()
                        database.sessionDao().deleteSessionsExcept(null)
                        database.traceDao().deleteOrphans()
                        database.noteDao().deleteAll()
                        restoredEvents.forEach { database.snoreDao().insertEvent(it) }
                        logs.forEach { database.errorLogDao().insertLog(it) }
                        sessions.forEach { database.sessionDao().insertSession(it) }
                        copyTraces(sessions, staged, database)
                        database.noteDao().insert(staged.noteDao().getAllOnce())
                    }
                    committed = true
                    // The same night can still be on this phone
                    for (night in stagedNights.listFiles().orEmpty()) File(nights, night.name).let { it.deleteRecursively(); night.renameTo(it) }
                    applySettings(prefs, settings)
                    previousClips.forEach { it.deleteRecursively() }
                }
            } finally {
                staged.close()
            }
            return BackupResult(true, events.size, clipCount + partCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupException) {
            val reason = context.getString(e.text)
            Log.w(TAG, "Backup rejected: $reason")
            return BackupResult(false, errorMessage = context.getString(R.string.backup_rejected, reason))
        } catch (e: Exception) {
            // Damaged ZIPs, non-SQLite files and foreign schemas all end up here.
            Log.w(TAG, "Backup could not be restored", e)
            val reason = context.getString(if (e.isNoSpace()) R.string.backup_no_space_here else R.string.backup_damaged_or_foreign)
            return BackupResult(false, errorMessage = context.getString(R.string.backup_rejected, reason))
        } finally {
            context.deleteDatabase(RESTORE_DB_NAME)
            stagedNights.deleteRecursively()
            if (!committed) stagingDir.deleteRecursively()
        }
    }

    /** Unpacks the database to [databaseFile], clips to [clipDir] and other recordings to [nightDir]; returns the manifest text. */
    private suspend fun extractBackup(
        input: InputStream,
        databaseFile: File,
        clipDir: File,
        nightDir: File,
        freeBytes: () -> Long,
        onProgress: ((bytes: Long) -> Unit)?
    ): String {
        var manifest: String? = null
        var hasDatabase = false
        val seen = mutableSetOf<String>()
        var bytes = 0L

        // A ZipInputStream reports any non-ZIP input as an empty archive, which fails the check below.
        val zipIn = ZipInputStream(input)
        while (true) {
            currentCoroutineContext().ensureActive()
            val name = zipIn.nextEntry?.name ?: break
            if (!seen.add(name)) throw BackupException(R.string.backup_damaged)
            when {
                name == MANIFEST_ENTRY -> manifest = readLimited(zipIn)
                name == DATABASE_ENTRY -> {
                    FileOutputStream(databaseFile).use { zipIn.copyTo(it) }
                    hasDatabase = true
                }
                name.startsWith(AUDIO_PREFIX) -> {
                    val clipName = name.removePrefix(AUDIO_PREFIX)
                    // Also what stops "audio/../../x" from escaping the staging folder.
                    if (!SAFE_CLIP_NAME.matches(clipName)) throw BackupException(R.string.backup_damaged)
                    clipDir.mkdirs()
                    bytes += FileOutputStream(File(clipDir, clipName)).use { zipIn.copyTo(it) }
                    onProgress?.invoke(bytes)
                }
                name.startsWith(NIGHTS_PREFIX) -> {
                    val partName = name.removePrefix(NIGHTS_PREFIX)
                    if (!SAFE_NIGHT_NAME.matches(partName)) throw BackupException(R.string.backup_damaged)
                    // As when recording them, because they are what fills a phone
                    if (freeBytes() < SessionRecordingStore.MIN_FREE_BYTES) throw BackupException(R.string.backup_no_space_here)
                    val part = File(nightDir, partName).also { it.parentFile?.mkdirs() }
                    bytes += FileOutputStream(part).use { zipIn.copyTo(it) }
                    onProgress?.invoke(bytes)
                }
            }
            zipIn.closeEntry()
        }
        if (!hasDatabase) throw BackupException(R.string.backup_damaged_or_foreign)
        return manifest ?: throw BackupException(R.string.backup_damaged_or_foreign)
    }

    private fun readLimited(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            bytes.write(buffer, 0, read)
            if (bytes.size() > MAX_MANIFEST_BYTES) throw BackupException(R.string.backup_damaged)
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun parseManifest(text: String): JSONObject {
        val manifest = JSONObject(text)
        if (manifest.optString("app") != APP_ID) {
            throw BackupException(R.string.backup_foreign)
        }
        if (manifest.getInt("formatVersion") > FORMAT_VERSION) {
            throw BackupException(R.string.backup_newer)
        }
        return manifest
    }

    private fun checkDatabaseFile(file: File, currentVersion: Int) {
        val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        SQLiteDatabase.openDatabase(file.path, null, flags).use { db ->
            if (db.version > currentVersion) {
                throw BackupException(R.string.backup_newer)
            }
            if (db.version < 1) throw BackupException(R.string.backup_foreign)
            db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                if (!cursor.moveToFirst() || !cursor.getString(0).equals("ok", ignoreCase = true)) {
                    throw BackupException(R.string.backup_damaged)
                }
            }
        }
    }

    private fun settingsToJson(prefs: SharedPreferences): JSONObject {
        val json = JSONObject()
        val saved = prefs.all
        BOOLEAN_SETTINGS.forEach { key -> (saved[key] as? Boolean)?.let { json.put(key, it) } }
        // Through the decimal text, as toDouble() would turn 0.15f into 0.15000000596...
        FLOAT_SETTINGS.forEach { key -> (saved[key] as? Float)?.let { json.put(key, it.toString().toDouble()) } }
        INT_SETTINGS.keys.forEach { key -> (saved[key] as? Int)?.let { json.put(key, it) } }
        ENUM_SETTINGS.keys.forEach { key -> (saved[key] as? String)?.let { json.put(key, it) } }
        (saved[SHORTCUT_SETTING] as? String)?.let { json.put(SHORTCUT_SETTING, it) }
        (saved[DAYS_SETTING] as? Set<*>)?.let { days ->
            json.put(DAYS_SETTING, JSONArray(days.mapNotNull { it.toString().toIntOrNull() }.sorted()))
        }
        return json
    }

    /** Type-checks every known setting, so that a bad value is found before anything is replaced. */
    private fun parseSettings(manifest: JSONObject): Map<String, Any> {
        val json = manifest.getJSONObject("settings")
        val settings = mutableMapOf<String, Any>()
        val invalid = BackupException(R.string.backup_invalid_settings)

        BOOLEAN_SETTINGS.filter(json::has).forEach { key ->
            settings[key] = json.get(key) as? Boolean ?: throw invalid
        }
        FLOAT_SETTINGS.filter(json::has).forEach { key ->
            val value = (json.get(key) as? Number)?.toFloat()
            settings[key] = value?.takeIf { it.isFinite() } ?: throw invalid
        }
        INT_SETTINGS.filterKeys(json::has).forEach { (key, range) ->
            settings[key] = (json.get(key) as? Int)?.takeIf { it in range } ?: throw invalid
        }
        ENUM_SETTINGS.filterKeys(json::has).forEach { (key, names) ->
            settings[key] = (json.get(key) as? String)?.takeIf { it in names } ?: throw invalid
        }
        if (json.has(SHORTCUT_SETTING)) {
            settings[SHORTCUT_SETTING] = (json.get(SHORTCUT_SETTING) as? String)
                ?.takeIf { KeyChord.parse(it)?.isAllowedForMonitoring == true } ?: throw invalid
        }
        if (json.has(DAYS_SETTING)) {
            val days = json.get(DAYS_SETTING) as? JSONArray ?: throw invalid
            settings[DAYS_SETTING] = (0 until days.length()).map { index ->
                (days.get(index) as? Int)?.takeIf { it in ScheduleSettings.ALL_DAYS }?.toString() ?: throw invalid
            }.toSet()
        }
        return settings
    }

    /** Makes the settings match the backup: one that isn't in it returns to its default. */
    @SuppressLint("ApplySharedPref") // already off the main thread; must be on disk before reporting success
    private fun applySettings(prefs: SharedPreferences, settings: Map<String, Any>) {
        val editor = prefs.edit()
        (BOOLEAN_SETTINGS + FLOAT_SETTINGS + INT_SETTINGS.keys + ENUM_SETTINGS.keys + DAYS_SETTING + SHORTCUT_SETTING)
            .forEach { editor.remove(it) }
        settings.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is Int -> editor.putInt(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it.toString() }.toSet())
            }
        }
        editor.commit()
    }
}
