package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.sound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

class NightSoundTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun file() = folder.newFile().apply { writeBytes(ByteArray(9)) }
    private fun episode(id: Int, from: Long, to: Long, file: File? = file()) =
        SnoreEvent(id, from + 1000, (to - from) / 1000.0, 50f, audioFilePath = file?.path, recordingStart = from, recordingSeconds = (to - from) / 1000.0)

    private fun part(from: Long, to: Long) = SoundPart(file(), from, to)

    @Test
    fun withoutAWholeNightTheEpisodesCanBeHeard() {
        val night = NightSound.of(emptyList(), listOf(episode(2, 50_000, 60_000), episode(1, 10_000, 30_000), episode(3, 80_000, 90_000, file = null)))!!
        assertEquals(listOf(10_000L..30_000L, 50_000L..60_000L), night.ranges)
        assertEquals(listOf(1, 2), night.parts.map { it.eventId })
        assertTrue(night.covers(30_000) && !night.covers(40_000))
        assertNull("Nothing was recorded", NightSound.of(emptyList(), listOf(episode(3, 80_000, 90_000, file = null))))
    }

    @Test
    fun aWholeNightNeedsNoEpisodesExceptBeforeItWasSwitchedOn() {
        val parts = listOf(part(20_000, 50_000), part(50_000, 80_000))
        val night = NightSound.of(parts, listOf(episode(1, 5_000, 9_000), episode(2, 15_000, 25_000), episode(3, 45_000, 55_000), episode(4, 60_000, 70_000, file = null)))!!
        assertEquals(listOf(5_000L, 15_000L, 20_000L, 50_000L), night.parts.map { it.startMillis })
        assertEquals("To the eye it is one recording", listOf(5_000L..9_000L, 15_000L..80_000L), night.ranges)
        assertEquals("The jump buttons know all episodes", listOf(5_000L, 15_000L, 45_000L, 60_000L), generateSequence(4_000L) { night.neighbour(it, 1) }.drop(1).toList())
    }

    @Test
    fun theLineStartsWithTheFirstSnoringAndStaysWhereItIsPut() {
        val night = NightSound.of(listOf(part(0, 100_000)), listOf(episode(1, 40_000, 50_000)))!!
        assertEquals(40_000L, night.line(null))
        assertEquals("In another night", 40_000L, night.line(500_000))
        assertEquals(7_000L, night.line(7_000))
        assertEquals(7_000L, night.playFrom(7_000))
        assertEquals("From the beginning again after the end", 40_000L, night.playFrom(100_000))
    }

    @Test
    fun backLeadsToTheStartOfAnEpisodeFirst() {
        val night = NightSound.of(emptyList(), listOf(episode(1, 10_000, 30_000), episode(2, 50_000, 60_000), episode(3, 80_000, 90_000)))!!
        assertEquals(50_000L, night.neighbour(55_000, -1))
        assertEquals(10_000L, night.neighbour(50_500, -1))
        assertEquals("There is nothing before the first one", 10_000L, night.neighbour(10_500, -1))
        assertEquals(80_000L, night.neighbour(50_000, 1))
        assertNull(night.neighbour(85_000, 1))
    }

    @Test
    fun aFingerFindsTheNextRecording() {
        val night = NightSound.of(emptyList(), listOf(episode(1, 10_000, 30_000), episode(2, 50_000, 60_000)))!!
        assertEquals(20_000L, night.snap(20_000, 5_000))
        assertEquals(30_000L, night.snap(34_000, 5_000))
        assertEquals("Too far away", 40_000L, night.snap(40_000, 5_000))
        assertEquals(50_000L, night.snap(46_000, 5_000))
    }

    @Test
    fun recordingsOfVersionOneKnowTheirLengthFromTheFile() {
        val clip = PcmFile(folder.root, "clip").apply { write(ShortArray(5 * 16_000)) }
        val old = SnoreEvent(7, 100_000, 2.5, 60f, audioFilePath = clip.file.path)
        assertEquals(SoundPart(clip.file, 100_000, 105_000, 7), old.sound())
        assertNull(old.copy(audioFilePath = null).sound())
    }

    /** Blocks as an encoder would write them. */
    private fun aac(name: String, blocks: Int, content: Int) = File(folder.root, "$name.aac").apply {
        outputStream().use { for (n in 0 until blocks) { val size = 100 + n % 50; it.write(Adts.header(size)); it.write(ByteArray(size) { content.toByte() }) } }
    }

    @Test
    fun compressedPartsAreJoinedWithSilenceInBetween() {
        val first = aac("a", 1000, 1)
        val second = aac("b", 500, 2)
        assertEquals("64 ms each", 64_000L, SoundFile.millis(first))
        val joined = File(folder.root, "night.aac")
        joined.outputStream().use { SoundFile.join(listOf(SoundPart(first, 0, 64_000), SoundPart(second, 164_000, 196_000)), it) }
        assertEquals("A moment in the file is the same moment of the night", 196_000.0, SoundFile.millis(joined).toDouble(), 64.0)
        assertEquals(first.length() + second.length() + 100_000 / 64 * 13, joined.length())
    }

    @Test
    fun aFileThatWasCutOffCanStillBeUsed() {
        val file = aac("c", 100, 3)
        java.io.RandomAccessFile(file, "rw").use { it.setLength(it.length() - 20) }
        assertEquals(99 * 64L, SoundFile.millis(file))
        assertEquals(0L, SoundFile.millis(File(folder.root, "empty.aac").apply { createNewFile() }))
    }

    @Test(expected = IOException::class)
    fun differentFormatsAreNotMixed() =
        SoundFile.join(listOf(SoundPart(aac("d", 1, 1), 0, 64), SoundPart(PcmFile(folder.root, "e").file, 64, 128)), ByteArrayOutputStream())
}
