package com.aistudio.snoredetector.afkwd

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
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
    private val folder = File(app.filesDir, "snore_clips")
    private lateinit var storage: ClipStorage
    private val dao get() = AppDatabase.getDatabase(app).snoreDao()

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        folder.deleteRecursively()
        folder.mkdirs()
        app.getSharedPreferences("snore_detector_preferences", 0).edit().clear().commit()
        storage = ClipStorage(app, dao)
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
    fun aNewUserStartsWithAMonth(): Unit = runBlocking {
        assertNull(storage.keep)
        add(daysAgo = 3)
        storage.chooseDefault(now)
        assertEquals(KeepRecordings.MONTH, storage.keep)
    }

    @Test
    fun nobodyLosesOldRecordingsByUpdating(): Unit = runBlocking {
        val old = add(daysAgo = 90)
        storage.chooseDefault(now)
        storage.deleteOld(now)
        assertEquals(KeepRecordings.ALWAYS, storage.keep)
        assertTrue(old.exists())
        storage.setKeep(KeepRecordings.WEEK)
        storage.chooseDefault(now)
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

    @Test
    fun aNightKeepsItsLoudestRecordings(): Unit = runBlocking {
        val clips = (0 until 40).map { add(daysAgo = 0, session = 2, loudest = 40f + it) }
        val other = add(daysAgo = 0, session = 3, loudest = 10f)
        storage.thinOut(2)
        assertEquals((clips.takeLast(ClipStorage.KEPT_PER_NIGHT) + other).map { it.path }.toSet(), recordings().toSet())
        assertEquals(31, folder.listFiles()!!.size)
    }
}
