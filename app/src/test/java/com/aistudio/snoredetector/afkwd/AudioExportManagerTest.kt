package com.aistudio.snoredetector.afkwd

import android.content.Intent
import android.net.Uri
import android.os.Parcel
import androidx.core.content.IntentCompat
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioExportManagerTest {

    @Test
    fun testAudioFileNameGeneration() {
        val timestamp = 1771372800000L // Specific epoch millis
        val event = SnoreEvent(id = 42, timestamp = timestamp, durationSeconds = 2.0, maxDb = 50f, audioFilePath = "/clips/snore_1.aac")
        assertTrue(AudioExportManager.formatAudioFileName(event).matches(Regex("SnoreDetector_2026-02-1\\d_\\d\\d-\\d\\d-\\d\\d\\.aac")))
        assertTrue("Several of the same second", AudioExportManager.formatAudioFileName(event, 2).endsWith("_2.aac"))
        assertTrue("Older recordings", AudioExportManager.formatAudioFileName(event.copy(audioFilePath = "/clips/snore_1.wav")).endsWith(".wav"))
    }

    @Test
    fun theFilePickerIsToldTheTypeOfTheRecording() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals("audio/aac", CreateRecording().createIntent(context, "SnoreDetector_1.aac").type)
        assertEquals("audio/x-wav", CreateRecording().createIntent(context, "SnoreDetector_1.wav").type)
    }

    @Test
    fun testCsvGenerationWithEvents() {
        val testEvents = listOf(
            SnoreEvent(
                id = 1, timestamp = 1771372800000L, durationSeconds = 24.5, maxDb = 48.52f, audioFilePath = "/dummy/path/audio.wav",
                peakDb = 55.18f, aboveRoomDb = 17f, likeness = 84.6f, snoreCount = 6
            ),
            SnoreEvent(id = 2, timestamp = 1771372860000L, durationSeconds = 1.8, maxDb = 62.0f, maxRms = 0.032f)
        )

        val lines = AudioExportManager.generateCsvContent(testEvents).trim().lines()
        assertEquals(
            "Timestamp,Datetime,Duration_Seconds,Snoring_Seconds,dB_Level,Loudest_dB,Above_Room_dB,Likeness_Percent,Snores,Intensity,AudioClip,Session_Start",
            lines[0]
        )
        val new = lines.single { it.startsWith("1771372800000") }
        assertTrue(new, new.contains(",24.5,24.5,48.5,55.2,17.0,84.6,6,"))
        assertTrue(new, new.contains("\"None\"")) // the file is gone
        // Entries of older versions have no values for the new criteria
        val old = lines.single { it.startsWith("1771372860000") }
        assertTrue(old, old.contains(",1.8,1.8,62.0,90.1,,,,"))
    }

    /** Android ends an app that puts more than about a megabyte into an intent. */
    @Test
    fun aLongHistoryIsSharedAsAFile() {
        val app = RuntimeEnvironment.getApplication()
        val year = List(20_000) { SnoreEvent(id = it, timestamp = it * 1_000_000L, durationSeconds = 24.5, maxDb = 48.5f) }
        val chooser = AudioExportManager.createShareTableIntent(app, year, emptyList())!!
        val parcel = Parcel.obtain().also { chooser.writeToParcel(it, 0) }
        assertTrue("${parcel.dataSize()} bytes", parcel.dataSize() < 10_000)
        parcel.recycle()
        val shared = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        val file = IntentCompat.getParcelableExtra(shared, Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals(20_001, app.contentResolver.openInputStream(file)!!.bufferedReader().readLines().size)
    }

    @Test
    fun aShorterExportLeavesNothingOfALongerFileBehind() {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.cacheDir, "table.csv").apply { writeText("x".repeat(100_000)) }
        assertTrue(AudioExportManager.exportCsvToUri(app, emptyList(), Uri.fromFile(file)))
        assertEquals(AudioExportManager.generateCsvContent(emptyList()), file.readText())
        assertFalse("Nothing was written, so it must not say so", AudioExportManager.exportCsvToUri(app, emptyList(), Uri.fromFile(File("/no/such/folder/x.csv"))))
    }
}
