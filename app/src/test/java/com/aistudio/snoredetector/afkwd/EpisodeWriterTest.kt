package com.aistudio.snoredetector.afkwd

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.EpisodeWriter
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.SnoreDetector
import com.aistudio.snoredetector.afkwd.dsp.SnoreEpisode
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
import org.junit.Assert.assertNull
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
    private val folder = File(app.filesDir, "snore_clips")
    private val db get() = AppDatabase.getDatabase(app)

    /** Three snores as the app would find them. */
    private val snores: List<Sound> by lazy {
        val detector = SnoreDetector()
        val samples = TestSounds(24.0).snoring(8.0, 18.0).samples()
        for (from in 0..samples.size - 1024 step 1024) detector.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L)
        detector.takeSnores()
    }

    /** Which write fails, as on a full disk, counted over all files. */
    private var failingWrite = 0
    private var writes = 0
    private var freeBytes = Long.MAX_VALUE

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        folder.deleteRecursively()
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
        val writer = EpisodeWriter(app, repository, CoroutineScope(Dispatchers.IO), ::createFile, { freeBytes }) { null }
        writer.save(updates.first())
        val deadline = System.nanoTime() + 5_000_000_000L
        while (db.snoreDao().getAllEvents().first().isEmpty() && System.nanoTime() < deadline) Thread.sleep(5)
        between()
        updates.drop(1).forEach(writer::save)
        writer.finish()
        db.snoreDao().getAllEvents().first()
    }

    private fun heard(event: SnoreEvent) = File(event.audioFilePath!!).samples().toList().chunked(16_000).map { it.first().toInt() }

    private fun problems() = runBlocking { db.errorLogDao().getAllLogs().first().map { it.message } }

    @Test
    fun aRecordingGrowsWithItsEpisode() {
        var early: SnoreEvent? = null
        val event = save(update(1, 5, isNew = true), update(1, 6), update(1, 7, isFinished = true)) { early = db.snoreDao().getAllEvents().first().single() }.single()
        assertEquals("It can be played from the beginning", listOf(1.0, 5_000L), listOf(early!!.recordingSeconds, early!!.recordingStart))
        assertEquals(listOf(5, 6, 7), heard(event))
        assertEquals(listOf(3.0, 5_000L), listOf(event.recordingSeconds, event.recordingStart))
        assertEquals(1, folder.list()!!.size)
    }

    @Test
    fun severalEpisodesCanBeOpen() {
        val events = save(update(1, 5, isNew = true), update(2, 50, isNew = true), update(1, 6, isFinished = true), update(2, 51, isFinished = true))
        assertEquals(listOf(listOf(5, 6), listOf(50, 51)), events.sortedBy { it.recordingStart }.map(::heard))
    }

    @Test
    fun anEpisodeThatBelongsToAnotherOneLosesItsEntryAndItsFile() {
        val event = save(update(1, 5, isNew = true), update(2, 7, isNew = true), update(1, 6, absorbed = listOf(2)), update(1, 7, isFinished = true)).single()
        assertEquals("Nothing is lost", listOf(5, 6, 7), heard(event))
        assertEquals(1, folder.list()!!.size)
    }

    @Test
    fun aStrongerPartTakesThePlaceOfTheOneBefore() {
        var first: SnoreEvent? = null
        val event = save(update(1, 5, isNew = true), stronger(1, 40), stronger(1, null), stronger(1, 90, isFinished = true)) { first = db.snoreDao().getAllEvents().first().single() }.single()
        assertEquals("There is something to hear from the beginning", 5_000L, first!!.recordingStart)
        assertEquals(listOf(90), heard(event))
        assertEquals(listOf(1.0, 90_000L), listOf(event.recordingSeconds, event.recordingStart))
        assertEquals("The others are gone", listOf(File(event.audioFilePath!!).name), folder.list()!!.toList())
    }

    @Test
    fun ifAStrongerPartCannotBeSavedTheOneBeforeStays() {
        failingWrite = 2
        val event = save(update(1, 5, isNew = true), stronger(1, 40), stronger(1, 90, isFinished = true)).single()
        assertEquals(listOf(5), heard(event))
        assertEquals("Nothing incomplete is left", 1, folder.list()!!.size)
        assertEquals(1, problems().size)
    }

    @Test
    fun aDeletedEntryLosesItsStrongestPartToo() {
        val events = save(update(1, 5, isNew = true), stronger(1, 40), stronger(1, 90, isFinished = true)) {
            db.snoreDao().deleteEvents(listOf(db.snoreDao().getAllEvents().first().single().id))
        }
        assertEquals(emptyList<SnoreEvent>(), events)
        assertEquals(0, folder.list()!!.size)
    }

    /** With only the strongest part recorded. @param second null if there was nothing stronger */
    private fun stronger(number: Int, second: Int?, isFinished: Boolean = false) = EpisodeUpdate(
        number, SnoreEpisode(snores, 0f), false, isFinished, emptyList(),
        second?.let { SoundPiece(it * 1000L, ShortArray(16_000) { _ -> it.toShort() }, (it + 1) * 16_000L) }, replacesAudio = true
    )

    @Test
    fun aDeletedEntryStaysDeletedWithItsRecording() {
        val events = save(update(1, 5, isNew = true), update(1, 6), update(1, 7), update(1, 8, isFinished = true)) {
            db.snoreDao().deleteEvents(listOf(db.snoreDao().getAllEvents().first().single().id))
        }
        assertEquals(emptyList<SnoreEvent>(), events)
        assertEquals("No file is left behind", 0, folder.list()!!.size)
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun withAFullDiskARecordingEndsInsteadOfHavingAHole() {
        failingWrite = 2
        val event = save(update(1, 5, isNew = true), update(1, 6), update(1, 7), update(1, 8, isFinished = true)).single()
        assertEquals(listOf(5), heard(event))
        assertEquals(1.0, event.recordingSeconds!!, 0.0)
        assertEquals("One report, not one every 15 seconds", 1, problems().size)
    }

    @Test
    fun recordingsDontFillThePhone() {
        freeBytes = 499_000_000
        val events = save(update(1, 5, isNew = true), update(2, 50, isNew = true), update(1, 6, isFinished = true), update(2, 51, isFinished = true))
        assertEquals(listOf(null, null), events.map { it.audioFilePath })
        assertEquals(listOf("Snoring was not recorded, because less than 500 MB of storage is free"), problems())
    }

    @Test
    fun aRecordingThatHasBegunIsFinished() {
        val event = save(update(1, 5, isNew = true), update(1, 6), update(1, 7, isFinished = true)) { freeBytes = 1 }.single()
        assertEquals(listOf(5, 6, 7), heard(event))
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun anEntryIsWorthKeepingWithoutARecording() {
        failingWrite = 1
        val event = save(update(1, 5, isNew = true), update(1, 6), update(1, 7, isFinished = true)).single()
        assertNull(event.audioFilePath)
        assertNull(event.recordingSeconds)
        assertTrue(event.snoreCount!! >= 3)
        assertEquals(1, problems().size)
    }
}
