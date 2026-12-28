package com.aistudio.snoredetector.afkwd

import android.content.Intent
import android.net.Uri
import android.os.Parcel
import androidx.core.content.IntentCompat
import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.EntrySound
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioExportManagerTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun testAudioFileNameGeneration() {
        val timestamp = 1771372800000L // Specific epoch millis
        val event = SnoreEvent(id = 42, timestamp = timestamp, durationSeconds = 2.0, maxDb = 50f)
        fun sound(file: String) = EntrySound(listOf(SoundPart(File(file), timestamp, timestamp + 2_000)), timestamp, timestamp + 2_000)
        assertTrue(AudioExportManager.formatAudioFileName(event, sound("/clips/snore_1.aac")).matches(Regex("SnoreDetector_2026-02-1\\d_\\d\\d-\\d\\d-\\d\\d\\.aac")))
        assertTrue("Several of the same second", AudioExportManager.formatAudioFileName(event, sound("/clips/snore_1.aac"), 2).endsWith("_2.aac"))
        assertTrue("Older recordings", AudioExportManager.formatAudioFileName(event, sound("/clips/snore_1.wav")).endsWith(".wav"))
    }

    /** Android can take the encoder away for a while. The night goes on without compression then. */
    @Test
    fun aNightWithAnUncompressedPartIsStillOneFile() {
        fun blocks(name: String) = File(folder.root, "$name.aac").apply { outputStream().use { for (n in 0 until 100) { it.write(Adts.header(90)); it.write(ByteArray(90) { n.toByte() }) } } }
        val before = blocks("0")
        val without = PcmFile(folder.root, "6400").apply { write(ShortArray(102_400) { (it % 30_000).toShort() }) }.file
        val after = blocks("12800")
        val parts = listOf(SoundPart(before, 0, 6_400), SoundPart(without, 6_400, 12_800), SoundPart(after, 12_800, 19_200))
        assertTrue(AudioExportManager.nightFileName(parts, 0L..19_200L).endsWith(".aac"))

        val night = ByteArrayOutputStream().also { SoundFile.join(parts, it) }.toByteArray()
        val length = before.length().toInt()
        assertArrayEquals(before.readBytes(), night.copyOf(length))
        assertArrayEquals(after.readBytes(), night.copyOfRange(night.size - length, night.size))
        // The encoder of the test passes the samples on as they are
        var at = length
        val samples = ByteArrayOutputStream()
        while (at < night.size - length) {
            val block = (night[at + 3].toInt() and 3 shl 11) or (night[at + 4].toInt() and 0xFF shl 3) or (night[at + 5].toInt() and 0xFF shr 5)
            samples.write(night, at + 7, block - 7)
            at += block
        }
        assertArrayEquals(without.readBytes().drop(WavWriter.HEADER_SIZE).toByteArray(), samples.toByteArray())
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
        val chooser = AudioExportManager.createShareTableIntent(app, year, emptyList()) { null }!!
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
