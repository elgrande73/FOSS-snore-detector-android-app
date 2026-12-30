package com.aistudio.snoredetector.afkwd

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.EpisodeWriter
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.SnoreEpisode
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundPiece
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EpisodeWriterTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val directory = SessionRecordingStore.directory(app)
    private val db get() = AppDatabase.getDatabase(app)

    /** Three snores as the app would find them. */
    private val snores: List<Sound> by lazy {
        val monitor = SnoreMonitor()
        val samples = TestSounds(24.0).snoring(8.0, 18.0).samples()
        (0..samples.size - 1024 step 1024).flatMap { from -> monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L) }
    }

    /** Which write fails, as on a full disk, counted over all files. */
    private var failingWrite = 0
    private var writes = 0
    private var freeBytes = Long.MAX_VALUE

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        directory.deleteRecursively()
    }

    @After
    fun tearDown() = AppTestData.resetDatabase()

    private fun createFile(folder: File, name: String): SoundFile {
        val file = PcmFile(folder, name)
        return object : SoundFile by file {
            override fun write(samples: ShortArray) {
                if (++writes == failingWrite) throw IOException("No space left on device")
                file.write(samples)
            }
        }
    }

    private fun update(number: Int, second: Int, isNew: Boolean = false, isFinished: Boolean = false, absorbed: List<Int> = emptyList()) = EpisodeUpdate(
        number, SnoreEpisode(snores, 0f), isNew, isFinished, absorbed, SoundPiece(second * 1000L, ShortArray(16_000) { second.toShort() }, (second + 1) * 16_000L)
    )

    /** Saves [updates] one after the other, with [between] after the first. */
    private fun save(vararg updates: EpisodeUpdate, between: suspend () -> Unit = {}): List<SnoreEvent> = runBlocking {
        val repository = SnoreRepository(db.snoreDao(), db.errorLogDao(), db.sessionDao(), db.traceDao())
        val writer = EpisodeWriter(app, repository, CoroutineScope(Dispatchers.IO), sessionStart = 3_000, ::createFile, { freeBytes }) { null }
        writer.save(updates.first())
        val deadline = System.nanoTime() + 5_000_000_000L
        while (db.snoreDao().getAllEvents().first().isEmpty() && System.nanoTime() < deadline) Thread.sleep(5)
        between()
        updates.drop(1).forEach(writer::save)
        writer.finish()
        db.snoreDao().getAllEvents().first()
    }

    /** What was recorded: the start of each part, and which seconds are in it. */
    private fun recorded() = SessionRecordingStore.list(directory).flatMap { it.parts }.map { part -> part.startMillis to part.file.samples().toList().chunked(16_000).map { it.first().toInt() } }
    private fun files() = directory.walk().filter { it.isFile }.map { it.relativeTo(directory).path }.sorted().toList()

    private fun problems() = runBlocking { db.errorLogDao().getAllLogs().first().map { it.message } }

    @Test
    fun aRecordingGrowsWithItsEpisode() {
        var early: List<Pair<Long, List<Int>>>? = null
        save(update(1, 5, isNew = true), update(1, 6), update(1, 7, isFinished = true)) { early = recorded() }.single()
        assertEquals("It can be played from the beginning", listOf(5_000L to listOf(5)), early)
        assertEquals(listOf(5_000L to listOf(5, 6, 7)), recorded())
        assertEquals("Its name says when it was and how long", listOf("episodes_3000/5000-3000.wav"), files())
        assertFalse("It is no whole night", SessionRecordingStore.list(directory).single().isWhole)
    }

    @Test
    fun severalEpisodesCanBeOpen() {
        val events = save(update(1, 5, isNew = true), update(2, 50, isNew = true), update(1, 6, isFinished = true), update(2, 51, isFinished = true))
        assertEquals(2, events.size)
        assertEquals(listOf(5_000L to listOf(5, 6), 50_000L to listOf(50, 51)), recorded())
    }

    @Test
    fun anEpisodeThatBelongsToAnotherOneLosesItsEntryAndItsFile() {
        save(update(1, 5, isNew = true), update(2, 7, isNew = true), update(1, 6, absorbed = listOf(2)), update(1, 7, isFinished = true)).single()
        assertEquals("Nothing is lost, and nothing is there twice", listOf(5_000L to listOf(5, 6, 7)), recorded())
    }

    @Test
    fun aDeletedEntryStaysDeletedWithItsRecording() {
        val events = save(update(1, 5, isNew = true), update(1, 6), update(1, 7), update(1, 8, isFinished = true)) {
            db.snoreDao().deleteEvents(listOf(db.snoreDao().getAllEvents().first().single().id))
        }
        assertEquals(emptyList<SnoreEvent>(), events)
        assertEquals("No file is left behind", emptyList<String>(), files())
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun withAFullDiskARecordingEndsInsteadOfHavingAHole() {
        failingWrite = 2
        save(update(1, 5, isNew = true), update(1, 6), update(1, 7), update(1, 8, isFinished = true)).single()
        assertEquals(listOf(5_000L to listOf(5)), recorded())
        assertEquals(listOf("episodes_3000/5000-1000.wav"), files())
        assertEquals("One report, not one every 15 seconds", 1, problems().size)
    }

    @Test
    fun recordingsDontFillThePhone() {
        freeBytes = 499_000_000
        val events = save(update(1, 5, isNew = true), update(2, 50, isNew = true), update(1, 6, isFinished = true), update(2, 51, isFinished = true))
        assertEquals(2, events.size)
        assertEquals(emptyList<String>(), files())
        assertEquals(listOf("Snoring was not recorded, because less than 500 MB of storage is free"), problems())
    }

    @Test
    fun aRecordingThatHasBegunIsFinished() {
        save(update(1, 5, isNew = true), update(1, 6), update(1, 7, isFinished = true)) { freeBytes = 1 }.single()
        assertEquals(listOf(5_000L to listOf(5, 6, 7)), recorded())
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun anEntryIsWorthKeepingWithoutARecording() {
        failingWrite = 1
        val event = save(update(1, 5, isNew = true), update(1, 6), update(1, 7, isFinished = true)).single()
        assertEquals("What has no sound in it is no recording", emptyList<Any>(), SessionRecordingStore.list(directory))
        assertTrue(event.snoreCount!! >= 3)
        assertEquals(1, problems().size)
    }
}
