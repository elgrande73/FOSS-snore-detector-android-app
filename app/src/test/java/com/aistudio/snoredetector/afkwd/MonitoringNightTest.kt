package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.AudioRecord
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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

    private fun record(samples: ShortArray, saveClips: Boolean = true, config: DetectionConfig = DetectionConfig()) {
        position = 0
        ShadowAudioRecord.setSourceProvider { _: AudioRecord ->
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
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
        val intent = DetectionSettings.putInto(Intent(app, SnoreDetectionService::class.java), config).putExtra("saveAudioClips", saveClips)
        val service = Robolectric.buildService(SnoreDetectionService::class.java, intent).create().startCommand(0, 1)
        waitFor { position + 1024 > samples.size }
        eventsBeforeStop = SnoreDetectionService.sessionEventCount.value
        service.destroy()
        waitFor { SnoreDetectionService.activeSessionId.value == null }
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("Timed out", condition())
    }

    @Test
    fun aNightIsStoredWithItsSnoresClipsAndTrace(): Unit = runBlocking {
        record(TestSounds(200.0).snoring(10.0, 70.0).speech(85.0, 120.0).snoring(140.0, 199.0, level = 56.0).samples())
        val db = AppDatabase.getDatabase(app)

        val (first, second) = db.snoreDao().getAllEvents().first().sortedBy { it.timestamp }.also { assertEquals(2, it.size) }
        assertEquals(start + 10_000.0, first.timestamp.toDouble(), 500.0)
        assertEquals(60.0, first.durationSeconds, 4.0)
        assertTrue("${first.snoreCount}", first.snoreCount!! in 12..16)
        assertTrue("${first.likeness}", first.likeness!! >= 60f)
        assertTrue("${first.aboveRoomDb}", first.aboveRoomDb!! in 14f..26f)
        assertEquals(50f, first.maxDb, 4f)
        assertTrue(first.peakDb!! > first.maxDb)
        assertTrue("The second one is louder", second.maxDb > first.maxDb + 5)
        // 12 seconds of sound, 16 bit
        listOf(first, second).forEach { assertEquals(12 * 32_000L + 44, File(it.audioFilePath!!).length()) }

        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(session.id, first.sessionId)
        assertEquals(2, session.snoreEventCount)
        assertEquals(200 / 60.0, session.monitoredMinutes, 0.05)
        assertEquals(30f, session.backgroundDb!!, 3f)

        val trace = TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!
        assertEquals(first.snoreCount!! + second.snoreCount!!, trace.points.count { it.rejection == null })
        assertTrue("Speech is in the trace too", trace.points.count { it.rejection != null } >= 5)
        assertEquals(4, trace.roomDb.size)
        assertTrue(trace.roomDb.all { it in 27f..34f })
    }

    @Test
    fun aLongEpisodeStaysOneEntryAlthoughItIsSavedEveryMinute(): Unit = runBlocking {
        record(TestSounds(250.0).snoring(5.0, 249.0).samples(), saveClips = false)
        val event = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single()
        assertEquals(243.0, event.durationSeconds, 6.0)
        assertNull(event.audioFilePath)
        assertEquals(1, eventsBeforeStop)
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
