package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.AudioRecord
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowAudioRecord
import java.io.File

/** Plays recordings through the real monitoring service, much faster than real time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitoringNightTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val start = 1_790_000_000_000L

    @Volatile
    private var position = 0
    private var eventsBeforeStop = 0

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        SnoreDetectionService.clock = { start + position / 16L }
    }

    @After
    fun tearDown() {
        SnoreDetectionService.clock = System::currentTimeMillis
        ShadowAudioRecord.clearSource()
        AppTestData.resetDatabase()
    }

    /** @param failAt where the microphone stops working once, in seconds. Nobody hears the [outage] seconds after it. */
    private fun record(
        samples: ShortArray, saveClips: Boolean = true, recordsNight: Boolean = false, config: DetectionConfig = DetectionConfig(), failAt: Int? = null, outage: Int = 0,
        beforeRead: (Int) -> Unit = {}, beforeStop: () -> Unit = {}, switchNightAt: List<Int> = emptyList()
    ) {
        position = 0
        var hasFailed = false
        var missed = 0
        ShadowAudioRecord.setSourceProvider { _: AudioRecord ->
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    beforeRead(position)
                    if (failAt != null && !hasFailed && position >= failAt * 16_000) {
                        hasFailed = true
                        return AudioRecord.ERROR_DEAD_OBJECT
                    }
                    if (hasFailed && missed == 0) {
                        missed = outage * 16_000
                        position += missed
                    }
                    if (position + size > samples.size) {
                        Thread.sleep(5)
                        return 0
                    }
                    samples.copyInto(data, offset, position, position + size)
                    position += size
                    return size
                }
            }
        }
        val intent = DetectionSettings.putInto(Intent(app, SnoreDetectionService::class.java), config).putExtra("saveAudioClips", saveClips).putExtra("recordFullSession", recordsNight)
        val service = Robolectric.buildService(SnoreDetectionService::class.java, intent).create().startCommand(0, 1)
        // The settings reach a running service with another start
        switchNightAt.forEachIndexed { index, second ->
            waitFor { position >= second * 16_000 }
            service.get().onStartCommand(Intent(intent).putExtra("recordFullSession", recordsNight xor (index % 2 == 0)), 0, 2 + index)
        }
        waitFor { position + 1024 > samples.size }
        eventsBeforeStop = SnoreDetectionService.sessionEventCount.value
        beforeStop()
        service.destroy()
        waitFor { SnoreDetectionService.activeSessionId.value == null }
    }

    /** Here, the encoder passes sound on as it is, so a file has the samples between the headers of its blocks. */
    private fun samplesOf(file: File): ShortArray {
        assertEquals("aac", file.extension)
        val bytes = file.readBytes()
        val sound = java.io.ByteArrayOutputStream()
        var at = 0
        while (at < bytes.size) {
            val length = (bytes[at + 3].toInt() and 3 shl 11) or (bytes[at + 4].toInt() and 0xFF shl 3) or (bytes[at + 5].toInt() and 0xFF shr 5)
            sound.write(bytes, at + 7, length - 7)
            at += length
        }
        val samples = java.nio.ByteBuffer.wrap(sound.toByteArray()).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
        return ShortArray(samples.remaining()).also(samples::get)
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("Timed out", condition())
    }

    @Test
    fun aNightIsStoredWithItsSnoresClipsAndTrace(): Unit = runBlocking {
        val samples = TestSounds(230.0).snoring(10.0, 70.0).speech(85.0, 120.0).snoring(170.0, 229.0, level = 56.0).samples()
        record(samples)
        val db = AppDatabase.getDatabase(app)

        val (first, second) = db.snoreDao().getAllEvents().first().sortedBy { it.timestamp }.also { assertEquals(2, it.size) }
        assertEquals(start + 10_000.0, first.timestamp.toDouble(), 500.0)
        assertEquals(60.0, first.durationSeconds, 4.0)
        assertEquals(first.durationSeconds, first.snoringSeconds!!, 0.01)
        assertTrue("${first.snoreCount}", first.snoreCount!! in 12..16)
        assertTrue("${first.likeness}", first.likeness!! >= 60f)
        assertTrue("${first.aboveRoomDb}", first.aboveRoomDb!! in 14f..26f)
        assertEquals(50f, first.maxDb, 4f)
        assertTrue(first.peakDb!! > first.maxDb)
        assertTrue("The second one is louder", second.maxDb > first.maxDb + 5)
        // Their recordings have all of it, from a second before the first snore until a second after the last one
        for (event in listOf(first, second)) {
            assertTrue("${event.timestamp - event.recordingStart!!} ms before", event.timestamp - event.recordingStart!! in 900..1_100)
            assertTrue("${event.recordingSeconds} s", event.recordingSeconds!! - event.durationSeconds in 1.0..12.0)
            val from = ((event.recordingStart!! - start) * 16).toInt()
            val heard = samplesOf(File(event.audioFilePath!!))
            assertEquals((event.recordingSeconds!! * 16_000).toInt(), heard.size)
            assertArrayEquals("What was played", samples.copyOfRange(from, from + heard.size), heard)
        }

        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(session.id, first.sessionId)
        assertEquals(2, session.snoreEventCount)
        assertEquals(230 / 60.0, session.monitoredMinutes, 0.05)
        assertEquals(0.0, session.microphoneGapMinutes!!, 0.0)
        assertTrue(session.aboveRoomDb!! in 14f..30f)
        assertEquals(30f, session.backgroundDb!!, 3f)

        val trace = TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!
        assertEquals(first.snoreCount!! + second.snoreCount!!, trace.points.count { it.rejection == null })
        assertTrue("Speech is in the trace too", trace.points.count { it.rejection != null } >= 5)
        assertEquals(4, trace.roomDb.size)
        assertTrue(trace.roomDb.all { it in 27f..34f })
    }

    @Test
    fun aLongEpisodeStaysOneEntryAlthoughItIsSavedAgainAndAgain(): Unit = runBlocking {
        record(TestSounds(250.0).snoring(5.0, 249.0).samples(), saveClips = false)
        val event = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single()
        assertEquals(243.0, event.durationSeconds, 6.0)
        assertNull(event.audioFilePath)
        assertEquals(1, eventsBeforeStop)
    }

    @Test
    fun theFirstSnoreShowsUpAtOnce(): Unit = runBlocking {
        // Nobody has to wait for the end of the episode: the entry is there while the snoring goes on
        record(TestSounds(45.0).snoring(5.0, 44.0).samples(), beforeStop = {
            assertEquals(1, SnoreDetectionService.sessionEventCount.value)
            waitFor { runBlocking { AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().size } == 1 }
        })
        val event = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single()
        assertTrue(File(event.audioFilePath!!).exists())
        assertEquals("No drafts are left", 1, File(app.filesDir, "snore_clips").listFiles()!!.size)
    }

    @Test
    fun withARepetitionOfTwoTheSecondSnoreIsCountedAndStoredAtOnce(): Unit = runBlocking {
        // The recording ends half a second after the second snore, so nothing could have waited for more
        record(TestSounds(25.9).snore(20.0).snore(24.0).samples(), config = DetectionConfig(minSeries = 2), beforeStop = {
            assertEquals(2, SnoreDetectionService.sessionSnoreCount.value)
            assertEquals(1, SnoreDetectionService.sessionEventCount.value)
            assertTrue(SnoreDetectionService.isCurrentlySnoring.value)
            waitFor { runBlocking { AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().size } == 1 }
        })
        assertEquals(2, AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single().snoreCount)
    }

    @Test
    fun anEntryThatIsDeletedDuringItsEpisodeDoesNotComeBack(): Unit = runBlocking {
        val dao = AppDatabase.getDatabase(app).snoreDao()
        val snoring = TestSounds(100.0).snoring(10.0, 98.0).samples()
        val feed = snoring.size / 2
        var isDeleted = false
        record(snoring, beforeRead = { position ->
            if (!isDeleted && position > feed) runBlocking {
                waitFor { runBlocking { dao.getAllEvents().first().size } == 1 }
                dao.deleteEventById(dao.getAllEvents().first().single().id)
                isDeleted = true
            }
        })
        assertTrue(isDeleted)
        assertEquals(0, dao.getAllEvents().first().size)
    }

    @Test
    fun aNightGoesOnAfterTheMicrophoneFailed(): Unit = runBlocking {
        val samples = TestSounds(500.0).snoring(10.0, 60.0).snoring(300.0, 380.0).samples()
        record(samples, failAt = 70, outage = 200)
        val db = AppDatabase.getDatabase(app)
        val events = db.snoreDao().getAllEvents().first().sortedBy { it.timestamp }
        assertEquals("Snoring before and after", 2, events.size)
        assertEquals(start + 300_000.0, events[1].timestamp.toDouble(), 1000.0)

        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals("Still one session", 300 / 60.0, session.monitoredMinutes, 0.1)
        assertEquals(200 / 60.0, session.microphoneGapMinutes!!, 0.1)
        val gaps = TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!.gaps()
        assertEquals(listOf(Gap.MICROPHONE), gaps.map { it.second })
        val report = db.errorLogDao().getAllLogs().first().single()
        assertTrue(report.message, "The microphone delivered no sound" in report.message)
    }

    @Test
    fun snoringThatIsInterruptedIsRecordedFromTheFirstSnoreOn(): Unit = runBlocking {
        // What was reported for beta 11: snoring, talking, snoring, and only the end of it could be heard
        val samples = TestSounds(90.0).snoring(10.0, 24.0).speech(26.0, 40.0).snoring(42.0, 60.0, level = 56.0).samples()
        record(samples)
        val event = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single()
        assertEquals(start + 9_000.0, event.recordingStart!!.toDouble(), 300.0)
        assertTrue("${event.recordingSeconds} s", event.recordingSeconds!! in 50.0..56.0)
        assertEquals((event.recordingSeconds!! * 16_000).toInt(), samplesOf(File(event.audioFilePath!!)).size)
    }

    @Test
    fun aWholeNightIsRecordedWithoutTheTimeInWhichTheMicrophoneFailed(): Unit = runBlocking {
        val samples = TestSounds(300.0).snoring(10.0, 30.0).samples()
        val directory = SessionRecordingStore.directory(app)
        SessionRecordingStore.deleteAll(directory)
        record(samples, recordsNight = true, failAt = 60, outage = 100)
        waitFor { SessionRecordingStore.list(directory).single().parts.all { "-" in it.file.name } }
        val (before, after) = SessionRecordingStore.list(directory).single().parts
        assertEquals(60.0, (before.endMillis - before.startMillis) / 1000.0, 0.2)
        assertEquals(start + 160_000.0, after.startMillis.toDouble(), 200.0)
        assertEquals("All that was heard", samples.size - 100 * 16_000.0, samplesOf(before.file).size + samplesOf(after.file).size.toDouble(), 3_000.0)
        SessionRecordingStore.deleteAll(directory)
    }

    @Test
    fun theRecordingOfTheNightCanBeSwitchedWhileMonitoring(): Unit = runBlocking {
        val directory = SessionRecordingStore.directory(app)
        SessionRecordingStore.deleteAll(directory)
        // Not faster than ten times real time, so that the switch comes where it should
        record(TestSounds(240.0).samples(), switchNightAt = listOf(60, 120, 180), beforeRead = { Thread.sleep(5) })
        waitFor { SessionRecordingStore.list(directory).let { all -> all.size == 2 && all.all { night -> night.parts.all { "-" in it.file.name } } } }
        val (second, first) = SessionRecordingStore.list(directory).map { night -> night.parts.single().let { (it.startMillis - start) / 1000.0 to (it.endMillis - start) / 1000.0 } }
        assertEquals(60.0, first.first, 3.0)
        assertEquals(120.0, first.second, 3.0)
        assertEquals(180.0, second.first, 3.0)
        assertEquals("Until the end", 240.0, second.second, 1.0)
        SessionRecordingStore.deleteAll(directory)
    }

    @Test
    fun aSilencedMicrophoneIsNotAQuietNight(): Unit = runBlocking {
        val samples = TestSounds(300.0).snoring(10.0, 60.0).samples()
        samples.fill(0, 100 * 16_000, 250 * 16_000) // as if another app had taken the microphone
        record(samples)
        val session = AppDatabase.getDatabase(app).sessionDao().getAllSessionsOnce().single()
        assertEquals("Ten seconds pass until it is certain", 140 / 60.0, session.microphoneGapMinutes!!, 0.05)
        assertEquals(160 / 60.0, session.monitoredMinutes, 0.05)
    }

    @Test
    fun aQuietNightHasASessionButNoEntries(): Unit = runBlocking {
        record(TestSounds(70.0).samples())
        val db = AppDatabase.getDatabase(app)
        assertTrue(db.snoreDao().getAllEvents().first().isEmpty())
        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(0, session.snoreEventCount)
        assertNotNull(session.backgroundDb)
    }
}
