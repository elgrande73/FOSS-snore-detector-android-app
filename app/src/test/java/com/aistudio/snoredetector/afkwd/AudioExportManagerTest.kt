package com.aistudio.snoredetector.afkwd

import android.content.Intent
import android.net.Uri
import android.os.Parcel
import androidx.core.content.IntentCompat
import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.CreateRecording
import com.aistudio.snoredetector.afkwd.data.EntryFilter
import com.aistudio.snoredetector.afkwd.data.EntrySound
import com.aistudio.snoredetector.afkwd.data.ExportSummary
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryFilter
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.withSummary
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile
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
        fun sound(file: String) = EntrySound(listOf(SoundPart(File(file), timestamp - 1_000, timestamp + 2_000)))
        val episode = NightEntry.Snoring(timestamp, timestamp + 2_000, event)
        val time = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        assertEquals("SnoreDetector_${time.format(Date(timestamp))}.aac", AudioExportManager.formatAudioFileName(episode, sound("/clips/snore_1.aac")))
        assertTrue("Several of the same second", AudioExportManager.formatAudioFileName(episode, sound("/clips/snore_1.aac"), 2).endsWith("_2.aac"))
        assertTrue("Older recordings", AudioExportManager.formatAudioFileName(episode, sound("/clips/snore_1.wav")).endsWith(".wav"))
        // The name tells when the sound begins if only a part was recorded, for example because an episode got longer with other settings
        val longer = SnoreEvent(id = 43, timestamp = timestamp - 20_000, durationSeconds = 22.0, maxDb = 50f)
        assertEquals("SnoreDetector_${time.format(Date(timestamp - 1_000))}.aac", AudioExportManager.formatAudioFileName(NightEntry.Snoring(longer.timestamp, timestamp + 2_000, longer), sound("/clips/snore_1.aac")))
        val quiet = NightEntry.Quiet(timestamp - 600_000, timestamp + 60_000, sound("/clips/1.aac"))
        assertEquals("SnoreDetector_${time.format(Date(timestamp - 1_000))}_NoSnoring.aac", AudioExportManager.formatAudioFileName(quiet, quiet.sound!!))
    }

    /** What an export of all episodes has. */
    private fun exported(events: List<SnoreEvent>) = History.of(events, emptyList()).toExport(null).entries

    /** One minute of a night: 20 s without snoring, an episode of 10 s, and 30 s without snoring. */
    @Test
    fun timeWithoutSnoringIsExportedLikeAnEpisode() {
        val app = RuntimeEnvironment.getApplication()
        val start = 1_790_000_000_000L
        val night = ShortArray(60 * 16_000) { (it / 37 % 30_000).toShort() }
        val recordings = SessionRecordingStore.directory(app).also { it.deleteRecursively() }
        PcmFile(SessionRecordingStore.newRecording(recordings, start), "$start-60000").write(night)
        val episode = SnoreEvent(1, start + 20_000, 10.0, 50f, sessionId = 1, snoreCount = 4)
        fun session(id: Long, at: Long, events: List<SnoreEvent>) = MonitoringSession(id, at, at + 60_000, 0.0, detectionSettings = "minLoudness=7.0").withSummary(events)
        val history = History.of(listOf(episode), listOf(session(2, start + 86_400_000, emptyList()), session(1, start, listOf(episode))), SessionRecordingStore.list(recordings))
        assertEquals("Without a recording, it is still a row in the table", listOf(2L, 1L), Selection.all(history.nights, null).let { history.toExport(it.copy(sessions = emptySet())) }.nights.flatMap { it.sessionIds })

        val export = history.toExport(Selection.all(history.nights.takeLast(1), null))
        assertEquals("A minute without compression. The episode has a second more on both sides", 62 * 32_000L, export.bytes)
        val file = File(app.cacheDir, "export.zip")
        assertEquals(ExportSummary(true, exportedAudioCount = 3, missingAudioCount = 0), AudioExportManager.exportZipArchiveToUri(app, export, Uri.fromFile(file)))
        val time = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        val names = listOf("${time.format(Date(start))}_NoSnoring", time.format(Date(start + 20_000)), "${time.format(Date(start + 30_000))}_NoSnoring").map { "SnoreDetector_$it.wav" }
        ZipFile(file).use { zip ->
            assertEquals("The newest first", listOf("snoring_events.csv", "nightly_summaries.csv") + names.asReversed().map { "audio/$it" }, zip.entries().asSequence().map { it.name }.toList())
            fun samples(name: String) = File(folder.root, name).apply { outputStream().use { zip.getInputStream(zip.getEntry("audio/$name")).copyTo(it) } }.samples()
            assertArrayEquals(night.copyOfRange(0, 20 * 16_000), samples(names[0]))
            assertArrayEquals("With a second before and after it", night.copyOfRange(19 * 16_000, 31 * 16_000), samples(names[1]))
            assertArrayEquals(night.copyOfRange(30 * 16_000, 60 * 16_000), samples(names[2]))
            val rows = zip.getInputStream(zip.getEntry("snoring_events.csv")).bufferedReader().readLines().drop(1).map { it.split(',') }
            assertEquals("Every file has its row", names.asReversed().map { "\"$it\"" }, rows.map { it[9] })
            assertEquals(listOf("$start", "20.0", "", "", "", "", "0", "No snoring"), rows[2].filterIndexed { index, _ -> index in listOf(0, 2, 3, 4, 5, 6, 7, 8) })
            assertEquals("4", rows[1][7])
            assertEquals("Every row says when its session began", 1, rows.map { it[10] }.toSet().size)
            assertEquals("And only the night of these entries", 2, zip.getInputStream(zip.getEntry("nightly_summaries.csv")).bufferedReader().readLines().size)
        }

        // Only what is ticked, and without the tables
        val onlyQuiet = history.toExport(Selection.all(history.nights.takeLast(1), null, EntryFilter(HistoryFilter.QUIET)))
        assertEquals(2, AudioExportManager.exportZipArchiveToUri(app, onlyQuiet, Uri.fromFile(file), includeTables = false).exportedAudioCount)
        ZipFile(file).use { zip -> assertEquals(listOf(names[2], names[0]), zip.entries().asSequence().map { it.name }.toList()) }
        assertEquals("Without a selection, all episodes", listOf(episode), history.toExport(null).entries.map { (it.entry as NightEntry.Snoring).event })
        assertEquals("And all nights, the newest first", listOf(start + 86_400_000, start), history.toExport(null).nights.map { it.startTime })
        recordings.deleteRecursively()
    }

    /** Android can take the encoder away for a while. The night goes on without compression then. */
    @Test
    fun aNightWithAnUncompressedPartIsStillOneFile() {
        fun blocks(name: String) = File(folder.root, "$name.aac").apply { outputStream().use { for (n in 0 until 100) { it.write(Adts.header(90)); it.write(ByteArray(90) { n.toByte() }) } } }
        val before = blocks("0")
        val without = PcmFile(folder.root, "6400").apply { write(ShortArray(102_400) { (it % 30_000).toShort() }) }.file
        val after = blocks("12800")
        val parts = listOf(SoundPart(before, 0, 6_400), SoundPart(without, 6_400, 12_800), SoundPart(after, 12_800, 19_200))
        assertTrue(AudioExportManager.formatAudioFileName(null, EntrySound(parts)).endsWith("_Part.aac"))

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

        val lines = AudioExportManager.generateCsvContent(exported(testEvents)).trim().lines()
        assertEquals(
            "Timestamp,Datetime,Duration_Seconds,dB_Level,Loudest_dB,Above_Room_dB,Likeness_Percent,Snores,Intensity,AudioClip,Session_Start,Heard,Note",
            lines[0]
        )
        val new = lines.single { it.startsWith("1771372800000") }
        assertTrue(new, new.contains(",24.5,48.5,55.2,17.0,84.6,6,"))
        assertTrue(new, new.contains("\"None\"")) // the file is gone
        // Entries of older versions have no values for the new criteria
        val old = lines.single { it.startsWith("1771372860000") }
        assertTrue(old, old.contains(",1.8,62.0,90.1,,,,"))
    }

    /** How intense an episode was also depends on the others of its night, whether they are exported or not. */
    @Test
    fun aSelectedEpisodeIsAsIntenseAsInTheApp() {
        val events = List(8) { SnoreEvent(id = it + 1, timestamp = 1771372800000L + it * 600_000, durationSeconds = 30.0, maxDb = 50f, aboveRoomDb = if (it == 0) 30f else 10f) }
        val history = History.of(events, emptyList())
        for ((night, entry) in history.nights.flatMap { night -> night.entries.map { night to it } }) {
            val row = AudioExportManager.generateCsvContent(history.toExport(Selection().toggle(night, entry)).entries).trim().lines().single { "Timestamp" !in it }
            assertEquals(history.intensities.getValue((entry as NightEntry.Snoring).event.id).grade.label, row.split(',')[8])
        }
    }

    /** Android ends an app that puts more than about a megabyte into an intent. */
    @Test
    fun aLongHistoryIsSharedAsAFile() {
        val app = RuntimeEnvironment.getApplication()
        val year = List(20_000) { SnoreEvent(id = it, timestamp = it * 1_000_000L, durationSeconds = 24.5, maxDb = 48.5f) }
        val chooser = AudioExportManager.createShareTableIntent(app, exported(year))!!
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
