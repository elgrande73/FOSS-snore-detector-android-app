package com.aistudio.snoredetector.afkwd

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupContent
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipStorageTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val now = 1_790_000_000_000L
    private val day = 86_400_000L
    /** Of version 1. */
    private val folder = File(app.filesDir, "snore_clips")
    private val directory = SessionRecordingStore.directory(app)
    private lateinit var storage: ClipStorage
    private val dao get() = AppDatabase.getDatabase(app).snoreDao()

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        directory.deleteRecursively()
        folder.deleteRecursively()
        folder.mkdirs()
        app.getSharedPreferences("snore_detector_preferences", 0).edit().clear().commit()
        storage = ClipStorage(app, dao, AppDatabase.getDatabase(app).sessionDao())
    }

    @After
    fun tearDown() = AppTestData.resetDatabase()

    private suspend fun add(daysAgo: Int, session: Long = 1, loudest: Float = 50f): File {
        val file = File(folder, "clip${System.nanoTime()}.wav").apply { writeBytes(ByteArray(1000)) }
        dao.insertEvent(SnoreEvent(timestamp = now - daysAgo * day - 1, durationSeconds = 5.0, maxDb = 40f, peakDb = loudest, sessionId = session, audioFilePath = file.path))
        return file
    }

    private suspend fun recordings() = dao.getAllEvents().first().mapNotNull { it.audioFilePath }

    @Test
    fun whoeverHadNoRecordingsStartsWithAMonth(): Unit = runBlocking {
        assertNull(storage.keep)
        storage.chooseDefault()
        assertEquals(KeepRecordings.MONTH, storage.keep)
    }

    @Test
    fun nobodyLosesOldRecordingsByUpdating(): Unit = runBlocking {
        // Also if it is young on the day of the update
        val recording = add(daysAgo = 3)
        storage.chooseDefault()
        assertEquals(KeepRecordings.ALWAYS, storage.keep)
        storage.deleteOld(now + 90 * day)
        assertTrue(recording.exists())
        storage.setKeep(KeepRecordings.WEEK)
        storage.chooseDefault()
        assertEquals("A choice is never changed", KeepRecordings.WEEK, storage.keep)
    }

    @Test
    fun oldRecordingsGoButTheirEntriesStay(): Unit = runBlocking {
        val old = add(daysAgo = 8)
        val recent = add(daysAgo = 6)
        assertEquals(1, storage.countOlder(KeepRecordings.WEEK, now))
        storage.setKeep(KeepRecordings.WEEK)
        storage.deleteOld(now)
        assertEquals(listOf(recent.path), recordings())
        assertTrue(!old.exists() && recent.exists())
        assertEquals(2, dao.getAllEvents().first().size)
        assertEquals(1000, storage.usedBytes())
    }

    @Test
    fun recordingsWithoutAnEntryAreDeletedAfterADay(): Unit = runBlocking {
        val used = add(daysAgo = 9)
        val moved = File(folder, "restore_1/clip.wav").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(9)) }
        dao.insertEvent(SnoreEvent(timestamp = 5, durationSeconds = 5.0, maxDb = 40f, audioFilePath = "/old/place/clip.wav"))
        val leftOver = File(folder, "near_miss_1.wav").apply { writeBytes(ByteArray(9)) }
        val fresh = File(folder, "snore_2.wav").apply { writeBytes(ByteArray(9)) }
        for (file in listOf(used, moved, leftOver)) file.setLastModified(now - 2 * day)
        fresh.setLastModified(now - 1000)
        storage.deleteOrphans(now)
        assertTrue("The folder of an app can move", used.exists() && moved.exists())
        assertTrue("May still get its entry", fresh.exists())
        assertFalse(leftOver.exists())
    }

    /** Two episodes of ten seconds and one whole night of a minute, both from [daysAgo]. */
    private suspend fun addSession(daysAgo: Int): Long {
        val start = now - daysAgo * day - 3_600_000
        for (n in 0..1) PcmFile(SessionRecordingStore.newRecording(directory, start, isWhole = false), "${start + n * 60_000}-10000").write(ShortArray(16_000))
        PcmFile(SessionRecordingStore.newRecording(directory, start + 600_000), "${start + 600_000}-60000").write(ShortArray(32_000))
        AppDatabase.getDatabase(app).sessionDao().insertSession(MonitoringSession(startTime = start, endTime = start + 1_000_000, monitoredMinutes = 16.0))
        return start
    }

    @Test
    fun recordingsOfWholeNightsAlsoStayUntilTheUserChooses(): Unit = runBlocking {
        addSession(daysAgo = 3)
        storage.chooseDefault()
        assertEquals(KeepRecordings.ALWAYS, storage.keep)
    }

    @Test
    fun allRecordingsOfAnOldNightGoTogether(): Unit = runBlocking {
        val old = addSession(daysAgo = 8)
        val recent = addSession(daysAgo = 3)
        assertEquals("Two episodes and a whole night", 3, storage.countOlder(KeepRecordings.WEEK, now))
        assertEquals(0, storage.countOlder(KeepRecordings.MONTH, now))
        storage.setKeep(KeepRecordings.WEEK)
        storage.deleteOld(now)
        assertEquals(setOf("episodes_$recent", "session_${recent + 600_000}"), directory.list()!!.toSet())
        assertEquals("The night itself stays", 2, AppDatabase.getDatabase(app).sessionDao().getAllSessionsOnce().size)
        assertEquals((2 * 16_000 + 32_000) * 2 + 3 * 44L, storage.usedBytes())
        assertTrue(old < recent)
    }

    @Test
    fun aRecordingStaysAsLongAsItsNightDoes(): Unit = runBlocking {
        val kept = addSession(daysAgo = 9)
        val deleted = addSession(daysAgo = 5)
        AppDatabase.getDatabase(app).sessionDao().run { deleteSessionById(getAllSessionsOnce().first { it.startTime == deleted }.id) }
        // Left by an interrupted restore, by an app that was ended at once, and an episode whose session could not be stored
        File(directory, "restore_1/session_5").mkdirs()
        File(directory, "episodes_7").mkdirs()
        File(directory, "episodes_7/7.wav").createNewFile()
        val alone = now - 7 * day
        PcmFile(SessionRecordingStore.newRecording(directory, alone, isWhole = false), "$alone-10000").write(ShortArray(16_000))
        dao.insertEvent(SnoreEvent(timestamp = alone + 1_000, durationSeconds = 8.0, maxDb = 40f))
        directory.listFiles()!!.forEach { it.setLastModified(now - 2 * day) }
        storage.deleteOrphans(now)
        assertEquals(setOf("episodes_$kept", "session_${kept + 600_000}", "episodes_$alone"), directory.list()!!.toSet())
    }

    /** What counts can change, so a backup has all recordings of episodes, and of a whole night what its episodes need. */
    @Test
    fun theSizeOfABackupIsWhatItHas(): Unit = runBlocking {
        val start = addSession(daysAgo = 1)
        val clip = add(daysAgo = 90)
        dao.insertEvent(SnoreEvent(timestamp = start + 620_000, durationSeconds = 28.0, maxDb = 40f))
        val sizes = storage.backupBytes()
        val episodes = 2 * 32_044L + clip.length()
        assertEquals(mapOf(BackupContent.NO_RECORDINGS to 0L, BackupContent.EPISODES to episodes + 64_044 / 2, BackupContent.EVERYTHING to episodes + 64_044), sizes)
    }
}
