package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SessionRecorder
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import com.aistudio.snoredetector.afkwd.ui.afterColon
import com.aistudio.snoredetector.afkwd.ui.formatDuration
import com.aistudio.snoredetector.afkwd.ui.withWholeNumbers
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionRecorderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val failures = CopyOnWriteArrayList<Int>()
    private val start = 1_790_000_000_000L

    private fun recorder(
        directory: File,
        queueCapacity: Int = 2048,
        partMillis: Long = Long.MAX_VALUE,
        freeBytes: () -> Long = { Long.MAX_VALUE },
        createFile: (File, String) -> SoundFile = ::PcmFile
    ) = SessionRecorder(
        directory = directory,
        queueCapacity = queueCapacity,
        partMillis = partMillis,
        freeBytes = freeBytes,
        createFile = createFile,
        onFailure = { message, _ -> failures.add(message) }
    )

    /** Frames of 64 ms, the first of which begins at [start]. */
    private fun SessionRecorder.writeFrame(number: Int, value: Int = number, later: Long = 0) =
        write(ShortArray(1024) { (value + it % 7).toShort() }, start + (number + 1) * 64L + later)

    private fun SessionRecorder.finish() {
        close()
        awaitFinished(5000)
    }

    private fun record(directory: File) = SessionRecordingStore.list(directory).single()

    @Test
    fun recordsEveryFrameInOrder() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory)
        recorder.start()
        repeat(1000) { recorder.writeFrame(it) }
        recorder.finish()

        val recording = record(directory)
        val part = recording.parts.single()
        assertEquals((0 until 1000).flatMap { frame -> List(1024) { (frame + it % 7).toShort() } }, part.file.samples().toList())
        assertEquals(start, recording.startTimeMillis)
        assertEquals("The time comes from the name, nobody has to read the file", start..start + 64_000, part.startMillis..part.endMillis)
        assertEquals("$start-64000.wav", part.file.name)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun aNightIsSplitSoThatEveryMomentIsReachedQuickly() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory, partMillis = 6_400)
        recorder.start()
        repeat(250) { recorder.writeFrame(it) }
        recorder.finish()

        val parts = record(directory).parts
        assertEquals(listOf(0L, 6_400L, 12_800L), parts.map { it.startMillis - start })
        assertEquals(listOf(6_400L, 12_800L, 16_000L), parts.map { it.endMillis - start })
        assertEquals("Nothing is lost between them", (0 until 250).flatMap { frame -> List(1024) { (frame + it % 7).toShort() } }, parts.flatMap { it.file.samples().toList() })
    }

    @Test
    fun theLastPartOfARunningSessionCanBeHeard() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory, partMillis = 6_400)
        recorder.start()
        repeat(150) { recorder.writeFrame(it) }
        waitUntil { SessionRecordingStore.list(directory).singleOrNull()?.seconds == 9L }
        assertEquals(listOf("$start-6400.wav", "${start + 6400}.wav"), record(directory).parts.map { it.file.name })
        recorder.finish()
    }

    @Test
    fun writeNeverBlocksAndTimesStayRightAfterDroppedFrames() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory, queueCapacity = 2)

        // Nothing is consuming yet: stands in for storage that has stalled for more than half a minute
        val startNanos = System.nanoTime()
        repeat(500) { recorder.writeFrame(it) }
        assertTrue(System.nanoTime() - startNanos < 1_000_000_000L)
        recorder.start()
        waitUntil { SessionRecordingStore.list(directory).isNotEmpty() && record(directory).seconds == 0L && record(directory).parts.single().file.length() > 4000 }
        recorder.writeFrame(500)
        recorder.finish()

        assertEquals(listOf(0L, 500 * 64L), record(directory).parts.map { it.startMillis - start })
        assertEquals(500, record(directory).parts.last().file.samples().first().toInt())
    }

    @Test
    fun soundThatWaitedForTheAppGetsItsRightTime() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory)
        recorder.start()
        // Half a second passes between switching the microphone on and the first look at it. After that, all comes at once
        repeat(100) { recorder.writeFrame(it, later = (550L - it * 60).coerceAtLeast(0)) }
        recorder.finish()
        assertEquals(start..start + 6_400, record(directory).parts.single().let { it.startMillis..it.endMillis })
    }

    @Test
    fun aMicrophoneThatWasGoneLeavesAHoleAtTheRightTime() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory)
        recorder.start()
        repeat(100) { recorder.writeFrame(it, later = (it % 5) * 90L) } // the clock is never exact
        repeat(100) { recorder.writeFrame(100 + it, later = 60_000) }
        recorder.finish()

        val (before, after) = record(directory).parts
        assertEquals(start..start + 6_400, before.startMillis..before.endMillis)
        assertEquals(start + 66_400..start + 72_800, after.startMillis..after.endMillis)
    }

    @Test
    fun aBusyPhoneOnlyMakesSoundLateNotMissing() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory)
        recorder.start()
        repeat(100) { recorder.writeFrame(it) }
        // For 3.8 seconds the app did not get to it. Then it fetches everything at once
        for (number in 100 until 160) recorder.writeFrame(number, later = (159 - number) * 64L)
        for (number in 160 until 400) recorder.writeFrame(number)
        recorder.finish()

        val part = record(directory).parts.single()
        assertEquals(start, part.startMillis)
        assertEquals(400 * 64L, part.endMillis - part.startMillis)
    }

    @Test
    fun aSmallLossIsNoticedWithinSeconds() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory)
        recorder.start()
        repeat(100) { recorder.writeFrame(it) }
        // 1.5 seconds never arrived
        for (number in 100 until 600) recorder.writeFrame(number, later = 1_500)
        recorder.finish()

        val (before, after) = record(directory).parts
        assertEquals(start, before.startMillis)
        assertTrue("${before.endMillis - start} ms", before.endMillis - start in 100 * 64L..100 * 64L + 5_200)
        assertEquals("From here on, the time is right again", start + 600 * 64L + 1_500, after.endMillis)
        assertEquals("Nothing that arrived is lost", 600 * 64L, (before.endMillis - before.startMillis) + (after.endMillis - after.startMillis))
    }

    @Test
    fun theNightGoesOnAfterTheEncoderOfAPartIsGone() {
        val directory = tempFolder.newFolder()
        /** Works for the first 100 frames only. */
        class Failing(private val sound: SoundFile) : SoundFile by sound {
            private var frames = 0
            override fun write(samples: ShortArray) {
                check(frames++ < 100) { "Android took the encoder away" }
                sound.write(samples)
            }
        }
        val recorder = recorder(directory, createFile = { folder, name -> PcmFile(folder, name).let { if (name == "$start") Failing(it) else it } })
        recorder.start()
        repeat(150) { recorder.writeFrame(it) }
        recorder.finish()

        val parts = record(directory).parts
        assertEquals(listOf(0L to 6_400L, 6_400L to 9_600L), parts.map { it.startMillis - start to it.endMillis - start })
        assertEquals("Nothing is lost", (0 until 150).flatMap { frame -> List(1024) { (frame + it % 7).toShort() } }, parts.flatMap { it.file.samples().toList() })
        assertTrue(failures.isEmpty())
    }

    @Test
    fun aNightIsSavedAsOneFileInWhichTimesStillFit() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory, partMillis = 640)
        recorder.start()
        repeat(20) { recorder.writeFrame(it, value = 5) }
        repeat(10) { recorder.writeFrame(20 + it, value = 9, later = 10_000) }
        recorder.finish()

        val saved = tempFolder.newFile()
        saved.outputStream().use { SoundFile.join(record(directory).parts, it) }
        assertHeaderMatchesFile(saved)
        val samples = saved.samples()
        assertEquals(((30 * 64 + 10_000) * 16), samples.size)
        assertEquals("The first part", 5, samples[0].toInt())
        assertEquals("Silence in the hole", 0, samples[(20 * 64 + 5_000) * 16].toInt())
        assertEquals("The part after it", 9, samples[(20 * 64 + 10_000) * 16].toInt())
    }

    @Test
    fun doesNotStartWhenStorageIsBelowTheReserve() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory, freeBytes = { 0L })
        recorder.start()
        recorder.writeFrame(0)
        recorder.awaitFinished(5000)

        assertTrue(SessionRecordingStore.list(directory).isEmpty())
        assertEquals(listOf(R.string.night_recording_skipped), failures)
    }

    @Test
    fun stopsAndFinishesTheFileWhenStorageRunsLowMidSession() {
        val directory = tempFolder.newFolder()
        val freeChecks = AtomicInteger(0)
        // Enough space for the check at start, none at the first check during recording
        val recorder = recorder(directory, freeBytes = {
            if (freeChecks.incrementAndGet() == 1) Long.MAX_VALUE else 0L
        })

        repeat(1000) { recorder.writeFrame(it) }
        recorder.start()
        recorder.awaitFinished(5000)

        val part = record(directory).parts.single()
        assertTrue(part.file.samples().size in 1..(999 * 1024))
        assertEquals("The name tells its length", part.file.samples().size / 16L, part.endMillis - part.startMillis)
        assertEquals(listOf(R.string.night_recording_stopped), failures)

        // Later frames from the detection loop are ignored without error
        recorder.writeFrame(1001)
        assertEquals(1, failures.size)
    }

    @Test
    fun failureToWriteIsReportedInsteadOfThrown() {
        // A regular file where the directory should be: nothing can be created inside it
        val notADirectory = tempFolder.newFile()
        val recorder = recorder(notADirectory)
        recorder.start()
        recorder.writeFrame(0)
        recorder.finish()

        assertEquals(listOf(R.string.night_recording_failed), failures)
    }

    @Test
    fun sessionWithoutAudioLeavesNoFile() {
        val directory = tempFolder.newFolder()
        val recorder = recorder(directory)
        recorder.start()
        recorder.finish()

        assertTrue(directory.list()!!.isEmpty())
    }

    /** A recording with one part of [seconds]. */
    private fun recording(directory: File, start: Long, seconds: Int = 1): SessionRecording {
        val folder = SessionRecordingStore.newRecording(directory, start)
        val part = PcmFile(folder, "$start").apply { write(ShortArray(seconds * 16_000)) }
        SessionRecordingStore.finishPart(part.file, start, seconds * 1000L)
        return SessionRecordingStore.list(directory).first { it.startTimeMillis == start }
    }

    /** One of version 1.1 or a beta: a single WAV file. */
    private fun oldRecording(directory: File, start: Long, seconds: Int = 1) =
        WavWriter.saveWavFile(File(directory, "session_$start.wav"), 16_000, listOf(ShortArray(seconds * 16_000)))

    @Test
    fun leftoversGoLater() {
        val directory = tempFolder.newFolder()
        recording(directory, 2)
        val leftovers = listOf(
            SessionRecordingStore.newRecording(directory, 10).apply { mkdirs() }, // the app was ended at once
            File(directory, "restore_7").also { recording(it, 3) } // while restoring a backup
        )
        val last = leftovers.maxOf { it.lastModified() }
        SessionRecordingStore.deleteLeftovers(directory, before = leftovers.minOf { it.lastModified() })
        assertTrue("They may be about to be used", leftovers.all { it.exists() })
        SessionRecordingStore.deleteLeftovers(directory, before = last + 1)
        assertTrue(leftovers.none { it.exists() })
        assertEquals(listOf(2L), SessionRecordingStore.list(directory).map { it.startTimeMillis })
    }

    @Test
    fun listIgnoresUnrelatedFilesAndSortsNewestFirst() {
        val directory = tempFolder.newFolder()
        recording(directory, 100)
        oldRecording(directory, 300, seconds = 5)
        recording(directory, 200, seconds = 3)
        File(directory, "session_abc.wav").writeBytes(ByteArray(10))
        File(directory, "notes.txt").writeBytes(ByteArray(10))
        File(directory, "session_200/notes.txt").writeBytes(ByteArray(10))

        assertEquals(listOf(300L to 5L, 200L to 3L, 100L to 1L), SessionRecordingStore.list(directory).map { it.startTimeMillis to it.seconds })

        SessionRecordingStore.delete(directory, SessionRecordingStore.list(directory)[1])
        assertEquals(listOf(300L, 100L), SessionRecordingStore.list(directory).map { it.startTimeMillis })
        SessionRecordingStore.deleteAll(directory)
        assertTrue(SessionRecordingStore.list(directory).isEmpty())
        assertTrue("unrelated files stay", File(directory, "notes.txt").exists())
    }

    @Test
    fun recordingsAreFoundByTheirSession() {
        val directory = tempFolder.newFolder()
        for (time in listOf(1_000L, 98_000L, 150_000L, 300_000L)) recording(directory, time, seconds = 5)
        val session = MonitoringSession(startTime = 100_000, endTime = 200_000, monitoredMinutes = 1.7)
        assertEquals("Also a second one, and one that began before the clock was corrected", listOf(150_000L, 98_000L), SessionRecordingStore.of(directory, session).map { it.startTimeMillis })
    }

    /** That happens at the end of every part. Whoever looks right then must not fail, because it would end the app. */
    @Test
    fun aRecordingCanGetItsFinalNameWhileAllAreListed() {
        val directory = tempFolder.newFolder()
        val folder = SessionRecordingStore.newRecording(directory, 1_000).apply { mkdirs() }
        val running = File(folder, "1000.aac").apply { outputStream().use { for (n in 1..100) { it.write(Adts.header(50)); it.write(ByteArray(50)) } } }
        val complete = File(folder, "1000-6400.aac")
        val isOver = AtomicBoolean()
        val recorder = Thread { while (!isOver.get()) { running.renameTo(complete); complete.renameTo(running) } }.apply { start() }
        val found = HashSet<List<LongRange>>()
        try {
            repeat(5_000) { found += SessionRecordingStore.list(directory).map { it.startTimeMillis..it.endTimeMillis } }
        } finally {
            isOver.set(true)
            recorder.join()
        }
        assertTrue("$found", listOf(1_000L..7_400L) in found && found.all { it.isEmpty() || it == listOf(1_000L..7_400L) })
    }

    @Test
    fun listOfMissingDirectoryIsEmpty() {
        assertTrue(SessionRecordingStore.list(File(tempFolder.root, "missing")).isEmpty())
    }

    @Test
    fun durationsSizesAndNamesAreReadable() {
        assertEquals("42 min", formatDuration(42 * 60.0))
        assertEquals("Seconds only matter for short times", listOf("59 s", "4 min 10 s", "53 min", "1 h"), listOf(59.0, 250.0, 3173.0, 3590.0).map(::formatDuration))
        assertEquals("But never an abbreviation", listOf("classic + AI", "AI only", "a clear pitch"), listOf("Classic + AI", "AI only", "A clear pitch").map { it.afterColon() })
        assertEquals("No line ends in them", "8:15 PM to 9:05 PM, 4_h_31_min and 8_min_2_s of 12 nights", "8:15 PM to 9:05 PM, 4 h 31 min and 8 min 2 s of 12 nights".withWholeNumbers().replace('\u00A0', '_'))
        assertEquals("120 MB", SessionRecordingStore.formatSize(8 * SessionRecordingStore.BYTES_PER_HOUR))
        val sizes = listOf(0L, 20_000L, 430_000L, 9_940_000L, 9_960_000L, 15_600_000L, 999_600_000L)
        assertEquals(listOf("0 MB", "0.1 MB", "0.4 MB", "9.9 MB", "10 MB", "16 MB", "1.0 GB"), sizes.map(SessionRecordingStore::formatSize))
        assertEquals("1.4 GB", SessionRecordingStore.formatSize(1_382_400_000))
        val parts = listOf(SoundPart(File("0.aac"), 0L, 3_600_000L), SoundPart(File("3600000.aac"), 3_600_000L, 7_200_000L))
        fun name(range: LongRange, of: List<SoundPart> = parts) = AudioExportManager.formatAudioFileName(null, NightSound.of(listOf(SessionRecording(0, of)), emptyList(), emptyMap())!!.between(range)!!)
        assertTrue(name(-5_000L..7_200_000L).matches(Regex("SnoreDetector_\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}_Part\\.aac")))
        assertEquals("The time is that of the first sound in the file", name(0L..7_200_000L), name(-5_000L..7_200_000L))
        assertNotEquals("A part has its own time", name(0L..7_200_000L), name(3_600_000L..3_700_000L))
        val episodes = listOf(SoundPart(File("0.aac"), 0L, 60_000L), SoundPart(File("3600000.aac"), 3_600_000L, 3_660_000L))
        assertEquals("Also if only episodes were recorded", name(3_600_000L..3_700_000L), name(1_800_000L..3_700_000L, episodes))
    }

    private val SessionRecording.seconds get() = (endTimeMillis - parts.first().startMillis) / 1000

    @Test
    fun updateHeaderSizesDoesNotDisturbTheWritePosition() {
        val file = tempFolder.newFile()
        java.io.FileOutputStream(file).use { out ->
            WavWriter.writeHeader(out, 1, 16000, 16, 0)
            out.write(ByteArray(10))
            WavWriter.updateHeaderSizes(out.channel)
            out.write(ByteArray(6))
            WavWriter.updateHeaderSizes(out.channel)
        }

        assertEquals(WavWriter.HEADER_SIZE + 16L, file.length())
        assertHeaderMatchesFile(file)
    }

    private fun assertHeaderMatchesFile(file: File) {
        fun littleEndianInt(offset: Int) = ByteBuffer.wrap(file.readBytes(), offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val audioBytes = (file.length() - WavWriter.HEADER_SIZE).toInt()
        assertEquals("RIFF", String(file.readBytes(), 0, 4, Charsets.US_ASCII))
        assertEquals(audioBytes + 36, littleEndianInt(4))
        assertEquals(16000, littleEndianInt(24))
        assertEquals(audioBytes, littleEndianInt(40))
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            assertTrue("Did not happen", System.nanoTime() < deadline)
            Thread.sleep(5)
        }
    }

    /** Two episodes in one file, as they were with other settings, and a whole night next to them. */
    @Test
    fun whatIsDeletedIsCutOutOfEveryRecording() {
        val directory = tempFolder.newFolder()
        fun record(from: Int, until: Int, isWhole: Boolean) = PcmFile(SessionRecordingStore.newRecording(directory, start, isWhole), "${start + from * 1000}-${(until - from) * 1000}").run {
            // Every second has its own number
            for (second in from until until) write(ShortArray(16_000) { second.toShort() })
        }
        record(10, 100, isWhole = false)
        record(200, 220, isWhole = false)
        record(0, 300, isWhole = true)
        fun heard(isWhole: Boolean) = SessionRecordingStore.list(directory).filter { it.isWhole == isWhole }.flatMap { it.parts }.map { part ->
            val samples = part.file.samples()
            assertEquals("The name is right", part.endMillis - part.startMillis, samples.size / 16L)
            assertEquals((part.startMillis - start) / 1000 to (part.endMillis - 1 - start) / 1000, samples.first().toLong() to samples.last().toLong())
            samples.first()..samples.last()
        }
        fun time(from: Int, until: Int) = start + from * 1000..start + until * 1000

        SessionRecordingStore.cutOut(directory, listOf(time(150, 180)))
        assertEquals("Nothing was recorded there", listOf(10..99, 200..219), heard(isWhole = false))
        assertEquals(listOf(0..149, 180..299), heard(isWhole = true))
        SessionRecordingStore.cutOut(directory, listOf(time(40, 61), time(70, 80), time(72, 75)))
        assertEquals(listOf(10..39, 61..69, 80..99, 200..219), heard(isWhole = false))
        // What is left of a file is only its edge
        SessionRecordingStore.cutOut(directory, listOf(time(201, 230), time(11, 39)))
        assertEquals(listOf(61..69, 80..99), heard(isWhole = false))
        assertEquals(listOf(0..10, 61..69, 80..149, 180..200, 230..299), heard(isWhole = true))
        SessionRecordingStore.cutOut(directory, listOf(time(0, 300)))
        assertEquals("Without empty folders", emptyList<String>(), directory.list()!!.toList())
    }

    /** That is when people delete something. */
    @Test
    fun evenOnAFullDiskOnlyWhatIsDeletedIsGone() {
        val directory = tempFolder.newFolder()
        PcmFile(SessionRecordingStore.newRecording(directory, start), "$start-90000").run { for (second in 0 until 90) write(ShortArray(16_000) { second.toShort() }) }
        fun used() = directory.walk().filter { it.isFile }.sumOf { it.length() }
        val all = used()
        class FullDisk(file: File) : FilterOutputStream(FileOutputStream(file)) {
            override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)
            override fun write(bytes: ByteArray, from: Int, count: Int) {
                if (used() + count > all) throw IOException("No space left on device")
                out.write(bytes, from, count)
            }
        }
        SessionRecordingStore.cutOut(directory, listOf(start + 30_000..start + 60_000), open = ::FullDisk)
        assertEquals(listOf(0..29, 60..89), record(directory).parts.map { it.file.samples().let { samples -> samples.first()..samples.last() } })
        assertTrue("And there is more room now", used() < all * 7 / 10)
    }

    @Test
    fun deletingEverythingLeavesTheNightThatIsBeingRecorded() {
        val directory = tempFolder.newFolder()
        for ((from, isWhole) in listOf(start to true, start + 1_000_000 to true, start to false, start + 1_000_000 to false)) {
            PcmFile(SessionRecordingStore.newRecording(directory, from, isWhole), "$from-1000").write(ShortArray(16_000))
        }
        SessionRecordingStore.deleteAll(directory, before = start + 1_000_000)
        assertEquals(listOf("session_${start + 1_000_000}"), directory.list()!!.toList())
    }
}
