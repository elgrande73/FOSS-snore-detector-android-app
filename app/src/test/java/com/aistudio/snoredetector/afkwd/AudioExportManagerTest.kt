package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AudioExportManagerTest {

    @Test
    fun testAudioFileNameGeneration() {
        val timestamp = 1771372800000L // Specific epoch millis
        val fileName = AudioExportManager.formatAudioFileName(timestamp, eventId = 42)
        assertTrue(fileName.startsWith("SnoreDetector_"))
        assertTrue(fileName.endsWith(".wav"))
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
}
