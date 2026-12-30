package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupContent
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.BackupResult
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.Note
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.ownFile
import com.aistudio.snoredetector.afkwd.data.soundIn
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.schedule.AutoStopMode
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.RunningSessionStore
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.xmlpull.v1.XmlPullParser

/** Exercises backup and restore end to end on real ZIP files and real SQLite databases. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupManagerTest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var db: AppDatabase
    /** Of version 1. */
    private lateinit var clipsDir: File
    private lateinit var directory: File

    private val clipBytes = byteArrayOf(1, 2, 3, 4, 5)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clipsDir = File(context.filesDir, "snore_clips").apply {
            deleteRecursively()
            mkdirs()
        }
        directory = SessionRecordingStore.directory(context).also { it.deleteRecursively() }
    }

    @After
    fun tearDown() {
        db.close()
        clipsDir.deleteRecursively()
    }

    private fun event(id: Int, path: String?) = SnoreEvent(
        id = id,
        timestamp = 1771372800000L + id,
        durationSeconds = 2.5,
        maxDb = 61.0f,
        peakDb = 66f,
        aboveRoomDb = 19f,
        likeness = 82f,
        snoreCount = 3,
        audioFilePath = path
    )

    /** One event with a clip, one without, one error log and some non-default settings. */
    private fun seedOriginalData(): File = runBlocking {
        val clip = File(clipsDir, "snore_1.wav").apply { writeBytes(clipBytes) }
        db.snoreDao().insertEvent(event(1, clip.absolutePath))
        db.snoreDao().insertEvent(event(2, null))
        db.errorLogDao().insertLog(ErrorLog(id = 7, errorType = "TEST", message = "kept", diagnosticDetails = "d"))
        prefs.edit()
            .putFloat("minLoudness", 9.5f)
            .putFloat("minLikeness", 45f)
            .putInt("minSeries", 2)
            .putBoolean("ignoreDuringMediaPlayback", false)
            .putString("themeMode", "DARK")
            .putString("listener", "TOGETHER")
            .putInt("selectedAudioInputId", 42)
            .putString("selectedAudioInputName", "Headset")
            .commit()
        clip
    }

    private fun backupBytes(content: BackupContent = BackupContent.EPISODES): ByteArray = runBlocking {
        val out = ByteArrayOutputStream()
        val result = BackupManager.writeBackup(context, db, prefs, out, content)
        assertTrue(result.success)
        out.toByteArray()
    }

    private fun restore(bytes: ByteArray): BackupResult = runBlocking {
        BackupManager.restoreBackup(context, db, prefs, ByteArrayInputStream(bytes))
    }

    /** Replaces what [seedOriginalData] wrote, as if the user carried on using the app. */
    private fun replaceWithCurrentData(): File = runBlocking {
        db.snoreDao().deleteAllEvents()
        db.errorLogDao().deleteAllLogs()
        clipsDir.listFiles()?.forEach { it.deleteRecursively() }
        val clip = File(clipsDir, "snore_99.wav").apply { writeBytes(byteArrayOf(9, 9)) }
        db.snoreDao().insertEvent(event(99, clip.absolutePath))
        db.errorLogDao().insertLog(ErrorLog(id = 8, errorType = "CURRENT", message = "now", diagnosticDetails = "d"))
        prefs.edit().clear().putFloat("minLoudness", 20f).putString("themeMode", "LIGHT").commit()
        clip
    }

    private fun assertCurrentDataUntouched(result: BackupResult, currentClip: File) = runBlocking {
        assertFalse(result.success)
        assertTrue(result.errorMessage!!, result.errorMessage!!.contains("not changed"))
        val events = db.snoreDao().getAllEvents().first()
        assertEquals(listOf(99), events.map { it.id })
        assertEquals(currentClip.absolutePath, events.single().audioFilePath)
        assertArrayEquals(byteArrayOf(9, 9), currentClip.readBytes())
        assertEquals("CURRENT", db.errorLogDao().getAllLogs().first().single().errorType)
        assertEquals(20f, prefs.getFloat("minLoudness", 0f), 0f)
        assertEquals("LIGHT", prefs.getString("themeMode", null))
        assertEquals("Staged clips must be removed", listOf(currentClip.name), clipsDir.list()!!.toList())
        assertFalse(context.getDatabasePath("backup_restore.db").exists())
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun entriesOf(zip: ByteArray): Map<String, ByteArray> {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                entries[entry.name] = input.readBytes()
            }
        }
        return entries
    }

    /** Rewrites one entry of a valid backup, keeping everything else as exported. */
    private fun withEntry(backup: ByteArray, name: String, content: ByteArray?): ByteArray {
        val entries = entriesOf(backup).toMutableMap()
        if (content == null) entries.remove(name) else entries[name] = content
        return zipOf(*entries.toList().toTypedArray())
    }

    private fun withManifest(backup: ByteArray, change: (JSONObject) -> Unit): ByteArray {
        val manifest = JSONObject(String(entriesOf(backup).getValue("backup.json")))
        change(manifest)
        return withEntry(backup, "backup.json", manifest.toString().toByteArray())
    }

    @Test
    fun backupAndRestore_bringsBackHistoryLogsRecordingsAndSettings() = runBlocking {
        seedOriginalData()
        val backup = backupBytes()
        replaceWithCurrentData()

        val result = restore(backup)

        assertTrue(result.errorMessage, result.success)
        assertEquals(2, result.eventCount)
        assertEquals(1, result.recordingCount)

        val events = db.snoreDao().getAllEvents().first().sortedBy { it.id }
        assertEquals(listOf(1, 2), events.map { it.id })
        assertEquals(1771372800001L, events[0].timestamp)
        assertEquals(2.5, events[0].durationSeconds, 0.0001)
        assertNull(events[1].audioFilePath)
        val clip = File(events[0].audioFilePath!!)
        assertArrayEquals(clipBytes, clip.readBytes())
        assertTrue(
            "Clips of version 1 must stay under snore_clips, where Clear History finds them",
            clip.canonicalPath.startsWith(clipsDir.canonicalPath + File.separator)
        )
        assertEquals("kept", db.errorLogDao().getAllLogs().first().single().message)

        assertEquals(9.5f, prefs.getFloat("minLoudness", 0f), 0f)
        assertEquals(45f, prefs.getFloat("minLikeness", 0f), 0f)
        assertEquals(2, prefs.getInt("minSeries", 0))
        assertFalse(prefs.getBoolean("ignoreDuringMediaPlayback", true))
        assertEquals("DARK", prefs.getString("themeMode", null))
        assertEquals("TOGETHER", prefs.getString("listener", null))

        assertFalse("Replaced clips must be deleted", File(clipsDir, "snore_99.wav").exists())
        assertFalse(context.getDatabasePath("backup_restore.db").exists())
        assertFalse(context.getDatabasePath("backup_snapshot.db").exists())
    }

    @Test
    fun restoredBackup_canBeBackedUpAndRestoredAgain() = runBlocking {
        seedOriginalData()
        val note = Note(id = 7, startMillis = 1_000, endMillis = 2_000, text = "cat, funny")
        db.noteDao().insert(listOf(note))
        val first = backupBytes()
        db.noteDao().deleteAll()
        db.noteDao().insert(listOf(Note(startMillis = 5, endMillis = 6, text = "not in the backup")))
        assertTrue(restore(first).success)
        assertEquals("Notes too, instead of those on this phone", listOf(note), db.noteDao().getAllOnce())

        val second = backupBytes()
        assertEquals(setOf("database.db", "audio/snore_1.wav", "backup.json"), entriesOf(second).keys)
        assertTrue(restore(second).success)

        val clip = File(db.snoreDao().getAllEvents().first().first { it.id == 1 }.audioFilePath!!)
        assertArrayEquals(clipBytes, clip.readBytes())
        assertEquals("Only the live restore folder remains", 1, clipsDir.list()!!.size)
    }

    /** Two parts of ten seconds, in which every sample tells its place in the night. */
    private fun recordNight(start: Long): ShortArray {
        val samples = ShortArray(20 * 16_000) { (it % 30_011).toShort() }
        for (part in 0..1) PcmFile(SessionRecordingStore.newRecording(directory, start), "${start + part * 10_000}-10000").write(samples.copyOfRange(part * 160_000, (part + 1) * 160_000))
        return samples
    }

    private fun soundOf(entries: Map<String, ByteArray>) = entries.filterKeys { it.startsWith("audio/") || it.startsWith("nights/") }
    private suspend fun sizeOf(content: BackupContent) = ClipStorage(context, db.snoreDao(), db.sessionDao()).backupBytes().getValue(content)

    /** What the app plays of an episode. */
    private suspend fun heard(id: Int): ShortArray? = db.snoreDao().getAllEvents().first().first { it.id == id }.soundIn(SessionRecordingStore.list(directory))?.let { sound ->
        File(context.cacheDir, "heard.wav").apply { outputStream().use { SoundFile.join(sound.parts, it) } }.samples()
    }

    @Test
    fun episodesAreCutOutOfAWholeNight() = runBlocking {
        val start = 1771372800000L
        val night = recordNight(start)
        // An hour later, only the episodes were recorded. One of them doesn't count any more
        val later = start + 3_600_000
        val recorded = ShortArray(12 * 16_000) { (it % 20_011).toShort() }
        val folder = SessionRecordingStore.newRecording(directory, later, isWhole = false)
        PcmFile(folder, "${later + 9_000}-12000").write(recorded)
        PcmFile(folder, "${later + 60_000}-5000").write(ShortArray(5 * 16_000))
        // Where one part of the night ends and the next one begins, at its end, in the later one, and without a recording
        db.snoreDao().insertEvent(event(1, null).copy(timestamp = start + 8_000, durationSeconds = 4.0))
        db.snoreDao().insertEvent(event(2, null).copy(timestamp = start + 17_000, durationSeconds = 3.0))
        db.snoreDao().insertEvent(event(3, null).copy(timestamp = later + 10_000, durationSeconds = 10.0))
        db.snoreDao().insertEvent(event(4, null).copy(timestamp = start + 90_000, durationSeconds = 5.0))

        val size = sizeOf(BackupContent.EPISODES)
        val backup = backupBytes()
        val sounds = soundOf(entriesOf(backup))
        assertEquals(
            setOf(
                "nights/episodes_$start/${start + 7_000}-6000.wav", "nights/episodes_$start/${start + 16_000}-4000.wav",
                "nights/episodes_$later/${later + 9_000}-12000.wav", "nights/episodes_$later/${later + 60_000}-5000.wav"
            ), sounds.keys
        )
        assertEquals("What the settings say", sounds.values.sumOf { it.size }.toDouble(), size.toDouble(), 100.0)
        assertEquals("Only if somebody wants that", emptySet<String>(), soundOf(entriesOf(backupBytes(BackupContent.NO_RECORDINGS))).keys)

        // On another phone there is nothing but the backup
        directory.deleteRecursively()
        replaceWithCurrentData()
        assertEquals(BackupResult(true, eventCount = 4, recordingCount = 4), restore(backup))
        assertArrayEquals("With a second before and after it", night.copyOfRange(7 * 16_000, 13 * 16_000), heard(1))
        assertArrayEquals("Nothing was recorded after the end", night.copyOfRange(16 * 16_000, 20 * 16_000), heard(2))
        assertArrayEquals(recorded, heard(3))
        assertNull(heard(4))
        assertEquals("What doesn't count any more is there too", 5_000L, SessionRecordingStore.list(directory).first().parts.last().let { it.endMillis - it.startMillis })
        assertFalse("A whole night only if somebody wants that", SessionRecordingStore.list(directory).any { it.isWhole })
    }

    @Test
    fun everything_bringsBackWholeNightsToo() = runBlocking {
        val start = 1771372800000L
        val night = recordNight(start)
        val own = File(clipsDir, "snore_3.wav").apply { writeBytes(clipBytes) }
        db.snoreDao().insertEvent(event(1, null).copy(timestamp = start + 8_000, durationSeconds = 4.0))
        db.snoreDao().insertEvent(event(3, own.path).copy(timestamp = start - 3_600_000, durationSeconds = 1.0))
        db.sessionDao().insertSession(MonitoringSession(startTime = start, endTime = start + 20_000, monitoredMinutes = 1 / 3.0))

        val backup = backupBytes(BackupContent.EVERYTHING)
        val entries = entriesOf(backup)
        assertEquals("Nothing has to be cut out", setOf("audio/snore_3.wav", "nights/session_$start/$start-10000.wav", "nights/session_$start/${start + 10_000}-10000.wav"), soundOf(entries).keys)
        assertEquals("What the settings say", soundOf(entries).values.sumOf { it.size }.toLong(), sizeOf(BackupContent.EVERYTHING))
        assertTrue(sizeOf(BackupContent.EPISODES) in 1 until sizeOf(BackupContent.EVERYTHING))

        // This phone has a part of the same night, and another one
        File(directory, "session_$start/${start + 10_000}-10000.wav").delete()
        PcmFile(SessionRecordingStore.newRecording(directory, 5), "5-1000").write(ShortArray(16_000))
        replaceWithCurrentData()
        assertEquals(BackupResult(true, eventCount = 2, recordingCount = 3), restore(backup))
        assertEquals(listOf(start..start + 20_000, 5L..1_005L), SessionRecordingStore.list(directory).map { it.startTimeMillis..it.endTimeMillis })
        assertEquals("Nothing else stays behind", setOf("session_$start", "session_5"), directory.list()!!.toSet())
        assertArrayEquals(night.copyOfRange(7 * 16_000, 13 * 16_000), heard(1))
        assertArrayEquals(clipBytes, db.snoreDao().getAllEvents().first().first { it.id == 3 }.ownFile!!.readBytes())
    }

    /** Up to beta 22, every episode had a clip, and each night the settings with which it was recorded. */
    @Test
    fun aBackupOfABetaIsBroughtUpToDate() = runBlocking {
        val start = 1771372800000L
        val clip = File(clipsDir, "snore_1.wav")
        val samples = ShortArray(6 * 16_000) { (it % 20_011).toShort() }
        PcmFile(clipsDir, "snore_1").write(samples)
        val sounds = List(3) { TracePoint(start + 10_000 + it * 1_500, 1f, 15f, 80f, 5, null) }
        val session = db.sessionDao().insertSession(
            MonitoringSession(startTime = start, endTime = start + 60_000, monitoredMinutes = 1.0, snoreEventCount = 1, detectionSettings = "minLoudness=7.0;minLikeness=55.0;minSeries=3;maxBreak=30;ignoreMedia=true")
        )
        db.traceDao().save(SessionTrace(session, TraceCodec.encode(Trace(start, sounds, listOf(30f)))))
        db.snoreDao().insertEvent(event(1, clip.path).copy(timestamp = start + 10_000, durationSeconds = 4.0, sessionId = session, recordingStart = start + 9_000, recordingSeconds = 6.0))
        val backup = withManifest(backupBytes()) { it.put("formatVersion", 1) }
        assertEquals(setOf("audio/snore_1.wav"), soundOf(entriesOf(backup)).keys)

        replaceWithCurrentData()
        assertTrue(restore(backup).success)
        assertArrayEquals("It can be heard at once", samples, heard(1))
        NightCounter(context, db).update()
        val event = db.snoreDao().getAllEvents().first().single()
        assertEquals("It belongs to its time now", listOf(null, null, null), listOf(event.audioFilePath, event.recordingStart, event.recordingSeconds))
        assertEquals(listOf("episodes_$start/${start + 9_000}-6000.wav"), directory.walk().filter { it.isFile }.map { it.relativeTo(directory).path }.toList())
        assertArrayEquals(samples, heard(1))
        assertEquals("With the settings in use", NightCounter.markOf(DetectionConfig()), db.sessionDao().getAllSessionsOnce().single().detectionSettings)
    }

    @Test
    fun wholeNightsThatAreMissingOrDontFit_changeNothing() = runBlocking {
        val start = 1771372800000L
        recordNight(start)
        db.snoreDao().insertEvent(event(1, null).copy(timestamp = start + 8_000, durationSeconds = 4.0))
        val backup = backupBytes(BackupContent.EVERYTHING)
        directory.deleteRecursively()
        PcmFile(SessionRecordingStore.newRecording(directory, 5), "5-1000").write(ShortArray(16_000))
        val clip = replaceWithCurrentData()
        fun check(result: BackupResult, reason: String) {
            assertCurrentDataUntouched(result, clip)
            assertEquals("$reason Your data was not changed.", result.errorMessage)
            assertEquals(listOf("session_5"), directory.list()!!.toList())
        }

        val part = "nights/session_$start/$start-10000.wav"
        check(restore(withEntry(backup, part, null)), "This backup is incomplete: recordings are missing.")
        for (name in listOf("nights/../../evil.wav", "nights/session_1/../../evil.wav", "nights/other_1/2-3.wav", "nights/episodes_1/../evil.wav", "nights/session_1/2-3.txt", "nights//1-2.wav")) {
            check(restore(withEntry(backup, name, clipBytes)), "This backup is damaged.")
        }
        var isAsked = false
        val full = BackupManager.restoreBackup(context, db, prefs, ByteArrayInputStream(backup), freeBytes = { (if (isAsked) 499_000_000L else 600_000_000L).also { isAsked = true } })
        check(full, "This phone does not have enough space for the recordings in the backup.")
        // Without whole nights, it fits
        assertTrue(BackupManager.restoreBackup(context, db, prefs, ByteArrayInputStream(backupBytes()), freeBytes = { 499_000_000L }).success)
    }

    @Test
    fun manifestComesLast_soATruncatedBackupHasNone() {
        seedOriginalData()
        assertEquals("backup.json", entriesOf(backupBytes()).keys.last())
    }

    @Test
    fun backupWithoutRecordings_restoresEventsWithoutBrokenAudioPaths() = runBlocking {
        seedOriginalData()
        val backup = backupBytes(BackupContent.NO_RECORDINGS)
        assertFalse(entriesOf(backup).keys.any { it.startsWith("audio/") })
        replaceWithCurrentData()

        val result = restore(backup)

        assertTrue(result.errorMessage, result.success)
        assertEquals(0, result.recordingCount)
        val events = db.snoreDao().getAllEvents().first()
        assertEquals(2, events.size)
        assertTrue(events.all { it.audioFilePath == null })
    }

    @Test
    fun emptyDatabase_producesARestorableBackup() = runBlocking {
        val backup = backupBytes()
        seedOriginalData()

        assertTrue(restore(backup).success)
        assertTrue(db.snoreDao().getAllEvents().first().isEmpty())
    }

    @Test
    fun microphoneSelection_isNotBackedUpAndSurvivesRestore() {
        seedOriginalData()
        val backup = backupBytes()
        val settings = JSONObject(String(entriesOf(backup).getValue("backup.json"))).getJSONObject("settings")
        assertFalse(settings.has("selectedAudioInputId"))
        assertFalse(settings.has("selectedAudioInputName"))

        prefs.edit().putInt("selectedAudioInputId", 7).commit()
        assertTrue(restore(backup).success)
        assertEquals(7, prefs.getInt("selectedAudioInputId", 0))
    }

    @Test
    fun settingAbsentFromBackup_returnsToDefault() {
        val backup = backupBytes() // no settings saved yet
        prefs.edit().putFloat("minLoudness", 20f).commit()

        assertTrue(restore(backup).success)
        assertFalse(prefs.contains("minLoudness"))
    }

    @Test
    fun backupFromDatabaseVersion1_runsThroughMigrations() = runBlocking {
        val v1File = File(context.cacheDir, "v1.db").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(v1File, null).use { v1 ->
            v1.execSQL(
                "CREATE TABLE `snore_events` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, " +
                    "`durationSeconds` REAL NOT NULL, `maxDb` REAL NOT NULL, `maxRms` REAL NOT NULL, " +
                    "`meanZcr` REAL NOT NULL, `meanBandEnergy` REAL NOT NULL, " +
                    "`meanLowFreqRatio` REAL NOT NULL, `audioFilePath` TEXT)"
            )
            v1.execSQL(
                "INSERT INTO snore_events (timestamp, durationSeconds, maxDb, maxRms, meanZcr, " +
                    "meanBandEnergy, meanLowFreqRatio, audioFilePath) " +
                    "VALUES (1771372800000, 2.5, 61.0, 0.04, 0.08, 0.03, 0.78, " +
                    "'/data/user/0/old.package/files/snore_clips/snore_5.wav')"
            )
            v1.version = 1
        }
        val manifest = JSONObject()
            .put("app", "snore-detector")
            .put("formatVersion", 1)
            .put("eventCount", 1)
            .put("recordingCount", 1)
            .put("settings", JSONObject())
        val backup = zipOf(
            "database.db" to v1File.readBytes(),
            "audio/snore_5.wav" to clipBytes,
            "backup.json" to manifest.toString().toByteArray()
        )
        replaceWithCurrentData()

        val result = restore(backup)

        assertTrue(result.errorMessage, result.success)
        val restored = db.snoreDao().getAllEvents().first().single()
        assertEquals(1771372800000L, restored.timestamp)
        assertArrayEquals(clipBytes, File(restored.audioFilePath!!).readBytes())
        assertTrue("Path must be rebuilt for this install", restored.audioFilePath!!.startsWith(context.filesDir.path))
        assertTrue(db.errorLogDao().getAllLogs().first().isEmpty())
    }

    @Test
    fun fileThatIsNotAZip_isRefused() {
        val clip = replaceWithCurrentData()
        assertCurrentDataUntouched(restore("definitely not a backup".toByteArray()), clip)
    }

    @Test
    fun emptyFile_isRefused() {
        val clip = replaceWithCurrentData()
        assertCurrentDataUntouched(restore(ByteArray(0)), clip)
    }

    @Test
    fun unrelatedZip_isRefused() {
        val clip = replaceWithCurrentData()
        assertCurrentDataUntouched(restore(zipOf("photo.jpg" to clipBytes)), clip)
    }

    @Test
    fun truncatedBackup_isRefused() {
        seedOriginalData()
        val backup = backupBytes()
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup.copyOf(backup.size / 2)), clip)
    }

    @Test
    fun backupMissingItsDatabase_isRefused() {
        seedOriginalData()
        val backup = withEntry(backupBytes(), "database.db", null)
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun manifestThatIsNotJson_isRefused() {
        seedOriginalData()
        val backup = withEntry(backupBytes(), "backup.json", "{oops".toByteArray())
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun databaseThatIsNotSqlite_isRefused() {
        seedOriginalData()
        val backup = withEntry(backupBytes(), "database.db", ByteArray(4096) { 7 })
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun databaseWithAForeignSchema_isRefused() {
        val foreign = File(context.cacheDir, "foreign.db").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(foreign, null).use { other ->
            other.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, text TEXT)")
            other.version = 2
        }
        seedOriginalData()
        val backup = withEntry(backupBytes(), "database.db", foreign.readBytes())
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun databaseFromANewerAppVersion_isRefusedWithAClearReason() {
        val newer = File(context.cacheDir, "newer.db").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(newer, null).use { it.version = 999 }
        seedOriginalData()
        val backup = withEntry(backupBytes(), "database.db", newer.readBytes())
        val clip = replaceWithCurrentData()

        val result = restore(backup)

        assertCurrentDataUntouched(result, clip)
        assertTrue(result.errorMessage!!, result.errorMessage!!.contains("newer version"))
    }

    @Test
    fun newerBackupFormat_isRefused() {
        seedOriginalData()
        val backup = withManifest(backupBytes()) { it.put("formatVersion", 3) }
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun manifestFromAnotherApp_isRefused() {
        seedOriginalData()
        val backup = withManifest(backupBytes()) { it.put("app", "something-else") }
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun settingWithTheWrongType_isRefused() {
        seedOriginalData()
        val backup = withManifest(backupBytes()) {
            it.getJSONObject("settings").put("minLoudness", "loud")
        }
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun unknownThemeMode_isRefused() {
        seedOriginalData()
        val backup = withManifest(backupBytes()) {
            it.getJSONObject("settings").put("themeMode", "NEON")
        }
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun unknownSetting_isNotWrittenToPreferences() {
        seedOriginalData()
        val backup = withManifest(backupBytes()) {
            it.getJSONObject("settings").put("somethingElse", "value")
        }

        assertTrue(restore(backup).success)
        assertFalse(prefs.contains("somethingElse"))
    }

    @Test
    fun missingRecording_isRefused() {
        seedOriginalData()
        val backup = withEntry(backupBytes(), "audio/snore_1.wav", null)
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun eventCountMismatch_isRefused() {
        seedOriginalData()
        val backup = withManifest(backupBytes()) { it.put("eventCount", 3) }
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
    }

    @Test
    fun entryEscapingTheClipFolder_isRefusedAndWritesNothing() {
        seedOriginalData()
        val backup = withEntry(backupBytes(), "audio/../../evil.wav", clipBytes)
        val clip = replaceWithCurrentData()

        assertCurrentDataUntouched(restore(backup), clip)
        assertFalse(File(context.filesDir, "evil.wav").exists())
    }

    @Test
    fun audioPathInDatabase_cannotPointOutsideTheRestoredClips() = runBlocking {
        db.snoreDao().insertEvent(event(1, "/data/data/other/files/secret.txt"))
        val backup = withManifest(backupBytes()) { it.put("recordingCount", 0) }

        assertTrue(restore(backup).success)
        assertNull(db.snoreDao().getAllEvents().first().single().audioFilePath)
    }

    @Test
    fun cloudBackupRules_onlyAllowTheSettings() {
        for (rules in listOf(R.xml.backup_rules, R.xml.data_extraction_rules)) {
            val includes = mutableListOf<String>()
            val parser = context.resources.getXml(rules)
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "include") {
                    includes += parser.getAttributeValue(null, "domain") + ":" + parser.getAttributeValue(null, "path")
                }
            }
            assertEquals(listOf("sharedpref:snore_detector_preferences.xml"), includes)
        }
    }

    @Test
    fun viewModelRestore_updatesVisibleSettingsWithoutRestart() {
        val application = context as Application
        val viewModel = SnoreViewModel(application)
        val file = File(context.cacheDir, "viewmodel-backup.zip").apply { delete() }
        file.createNewFile()

        viewModel.tryDetection(DetectionConfig(minLoudness = 9f))
        viewModel.applyTried()
        viewModel.updateThemeMode(ThemeMode.DARK)
        var exported: BackupResult? = null
        viewModel.exportBackup(Uri.fromFile(file), BackupContent.EVERYTHING) { exported = it }
        awaitOnMainLooper { exported != null }
        assertTrue(exported!!.errorMessage, exported!!.success)
        assertNull(viewModel.backupProgressText.value)

        viewModel.tryDetection(DetectionConfig(minLoudness = 20f))
        viewModel.applyTried()
        viewModel.tryDetection(DetectionConfig(minLoudness = 15f))
        viewModel.updateThemeMode(ThemeMode.LIGHT)
        var restored: BackupResult? = null
        viewModel.restoreBackup(Uri.fromFile(file)) { restored = it }
        awaitOnMainLooper { restored != null }

        assertTrue(restored!!.errorMessage, restored!!.success)
        assertEquals(9f, viewModel.detection.value.minLoudness, 0f)
        assertNull("What was tried belongs to the settings from before", viewModel.tried.value)
        assertEquals(ThemeMode.DARK, viewModel.themeMode.value)
    }

    @Test
    fun nothingIsMonitoredWhileABackupIsRestored(): Unit = runBlocking {
        val application = context as Application
        shadowOf(application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val file = File(context.cacheDir, "slow-backup.zip").apply { writeBytes(backupBytes()) }
        val uri = Uri.parse("content://backups/slow")
        val isReading = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        shadowOf(context.contentResolver).registerInputStream(uri, object : FilterInputStream(file.inputStream()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                isReading.countDown()
                goOn.await(20, TimeUnit.SECONDS)
                return super.read(b, off, len)
            }
        })
        val restoring = async(Dispatchers.IO) { BackupManager.restoreBackupFromUri(context, uri) }
        try {
            assertTrue(isReading.await(20, TimeUnit.SECONDS))
            // In the app, from the tile, by another app
            assertFalse(MonitorControl.startMonitoring(context))
            assertEquals("A backup is being restored. Start monitoring when it is done.", ShadowToast.getTextOfLatestToast())
            assertNull(shadowOf(application).nextStartedService)
            // And whatever else gets that far
            val service = Robolectric.buildService(SnoreDetectionService::class.java, Intent(context, SnoreDetectionService::class.java)).create()
            service.startCommand(0, 1)
            assertFalse(SnoreDetectionService.isServiceRunning.value)
            assertNull(RunningSessionStore(context).activeSession())
            service.destroy()
        } finally {
            goOn.countDown()
        }
        assertTrue(restoring.await().success)
        assertTrue("And then it can start again", MonitorControl.startMonitoring(context))
    }

    @Test
    fun whoeverLeavesTheAppDuringTheLastStepStillGetsAllOfIt(): Unit = runBlocking {
        seedOriginalData()
        val start = 1771372800000L
        val night = SessionRecordingStore.newRecording(directory, start)
        PcmFile(night, "$start-60000").write(ShortArray(1600))
        val parts = SessionRecordingStore.list(directory).flatMap { it.parts }.map { it.file.name }
        val backup = backupBytes(BackupContent.EVERYTHING)
        db.close()
        directory.deleteRecursively()
        lateinit var restoring: Job
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries()
            .setQueryCallback({ sql, _ -> if (sql.startsWith("DELETE FROM snore_events")) restoring.cancel() }, Runnable::run).build()
        restoring = launch(Dispatchers.IO, start = CoroutineStart.LAZY) { BackupManager.restoreBackup(context, db, prefs, ByteArrayInputStream(backup)) }
        restoring.join()

        assertTrue(restoring.isCancelled)
        val events = db.snoreDao().getAllEvents().first()
        assertEquals(setOf(1, 2), events.map { it.id }.toSet())
        assertArrayEquals(clipBytes, File(events.single { it.id == 1 }.audioFilePath!!).readBytes())
        assertEquals(parts, SessionRecordingStore.list(directory).flatMap { it.parts }.map { it.file.name })
        assertEquals("DARK", prefs.getString("themeMode", null))
    }

    @Test
    fun viewModelRestore_reportsABadFile() {
        val viewModel = SnoreViewModel(context as Application)
        val file = File(context.cacheDir, "bad-backup.zip").apply { writeText("nope") }
        var result: BackupResult? = null

        viewModel.restoreBackup(Uri.fromFile(file)) { result = it }
        awaitOnMainLooper { result != null }

        assertNotNull(result)
        assertFalse(result!!.success)
    }

    private fun awaitOnMainLooper(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("Timed out", condition())
    }

    @Test
    fun sessionsAndScheduleSurviveARoundTrip() = runBlocking {
        val session = MonitoringSession(id = 5, startTime = 10, endTime = 20, monitoredMinutes = 300.0, snoreEventCount = 1)
        db.sessionDao().insertSession(session)
        db.snoreDao().insertEvent(event(1, null).copy(sessionId = 5))
        val trace = SessionTrace(5, TraceCodec.encode(Trace(10, listOf(TracePoint(10, 1.5f, 12f, 80f, 5, null)), listOf(31f))))
        db.traceDao().save(trace)
        val schedule = ScheduleSettings(
            startReminderEnabled = true,
            startMinuteOfDay = 1300,
            startDays = setOf(2, 6),
            autoStopEnabled = true,
            stopMode = AutoStopMode.AFTER_DURATION,
            stopDurationMinutes = 450
        )
        schedule.saveTo(prefs)
        prefs.edit().putBoolean("recordFullSession", true).putBoolean("automationControlEnabled", true).commit()
        val bytes = backupBytes()

        db.sessionDao().deleteSessionsExcept(null)
        db.sessionDao().insertSession(MonitoringSession(id = 9, startTime = 1, endTime = 2, monitoredMinutes = 1.0))
        prefs.edit().clear().commit()
        assertTrue(restore(bytes).success)

        assertEquals(listOf(session), db.sessionDao().getAllSessionsOnce())
        assertEquals(5L, db.snoreDao().getAllEvents().first().single().sessionId)
        assertArrayEquals(trace.data, db.traceDao().get(5)!!.data)
        assertEquals(schedule, ScheduleSettings.load(prefs))
        assertEquals("From a version with two switches", RecordingMode.NIGHTS, RecordingMode.load(prefs))
        assertFalse("Opening the app to other apps is never restored", prefs.contains("automationControlEnabled"))
    }

    @Test
    fun tagsAndShortcutSurviveARoundTrip() = runBlocking {
        db.sessionDao().insertSession(MonitoringSession(id = 5, startTime = 10, endTime = 20, monitoredMinutes = 3.0, tags = "Alcohol"))
        prefs.edit().putString(BackupManager.SHORTCUT_SETTING, "Alt+S").commit()
        val recording = RecordingMode.NIGHTS
        recording.saveTo(prefs)
        val bytes = backupBytes()

        prefs.edit().clear().commit()
        assertTrue(restore(bytes).success)

        assertEquals("Alcohol", db.sessionDao().getAllSessionsOnce().single().tags)
        assertEquals("Alt+S", prefs.getString(BackupManager.SHORTCUT_SETTING, null))
        assertEquals(recording, RecordingMode.load(prefs))
    }
}
