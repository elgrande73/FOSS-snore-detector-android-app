package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.sound
import com.aistudio.snoredetector.afkwd.data.soundIn
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NightSoundTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun file() = folder.newFile().apply { writeBytes(ByteArray(9)) }
    /** An episode that is recorded in this time, a second before and after it included. */
    private fun episode(id: Int, from: Long, to: Long, file: File? = file()) =
        SnoreEvent(id, from + 1000, (to - from) / 1000.0 - 2, 50f, audioFilePath = file?.path, recordingStart = from, recordingSeconds = (to - from) / 1000.0)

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
        assertEquals("The jump buttons know all episodes, and begin a second before them", listOf(5_000L, 15_000L, 45_000L, 60_000L), generateSequence(4_000L) { night.neighbour(it, 1) }.drop(1).toList())
    }

    @Test
    fun aNightStartsWithTheFirstSnoringAndGoesOnWhereTheLineIs() {
        val night = NightSound.of(listOf(part(0, 100_000)), listOf(episode(1, 40_000, 50_000)))!!
        assertEquals(40_000L, night.start)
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
    fun anEntryWithoutARecordingIsHeardFromTheWholeNight() {
        val night = SessionRecording(0, listOf(part(0, 100_000), part(100_000, 200_000)))
        fun entry(from: Long, to: Long) = SnoreEvent(7, from, (to - from) / 1000.0, 50f)
        val inside = entry(20_000, 30_000).soundIn(listOf(night))!!
        assertEquals(19_000L to 31_000L, inside.startMillis to inside.endMillis)
        assertEquals(listOf(night.parts[0].between(19_000, 31_000)), inside.parts)
        assertEquals("The file itself begins earlier", 0L, inside.parts.single().fileStartMillis)
        assertEquals("Over the border between two files", listOf(night.parts[0].between(94_000, 100_000), night.parts[1].between(100_000, 106_000)), entry(95_000, 105_000).soundIn(listOf(night))!!.parts)
        val last = entry(190_000, 210_000).soundIn(listOf(night))!!
        assertEquals("As far as there is something", 200_000L, last.endMillis)
        assertNull(entry(300_000, 310_000).soundIn(listOf(night)))
        val own = episode(1, 20_000, 30_000).soundIn(listOf(night))!!
        assertEquals("Its own one comes first", 1, own.parts.single().eventId)
        assertEquals(20_000L to 30_000L, own.startMillis to own.endMillis)
    }

    /** The betas of 2.0 recorded more than the episode. That is still in the file, but not heard as part of it. */
    @Test
    fun whatWasRecordedAroundAnEpisodeIsNotPartOfIt() {
        val event = SnoreEvent(7, 60_000, 10.0, 50f, audioFilePath = file().path, recordingStart = 40_000, recordingSeconds = 60.0)
        val part = event.sound()!!
        assertEquals(59_000L to 71_000L, part.startMillis to part.endMillis)
        assertEquals(40_000L, part.fileStartMillis)
        assertEquals(listOf(59_000L..71_000L), NightSound.of(emptyList(), listOf(event))!!.ranges)
    }

    @Test
    fun anyPartOfANightCanBeCutOut() {
        // Every second has its own number
        fun wav(name: String, from: Int, to: Int) = PcmFile(folder.root, name).also { file -> for (second in from until to) file.write(ShortArray(16_000) { second.toShort() }) }.file
        val parts = listOf(SoundPart(wav("a", 0, 60), 0, 60_000), SoundPart(wav("b", 70, 100), 70_000, 100_000))
        fun cut(from: Long, until: Long) = File(folder.root, "cut.wav").also { file -> file.outputStream().use { SoundFile.join(parts, it, from, until) } }.samples()
        val inside = cut(12_500, 14_000)
        assertEquals(24_000, inside.size)
        assertEquals(listOf(12, 12, 13, 13), listOf(0, 7_999, 8_000, 23_999).map { inside[it].toInt() })
        val across = cut(59_000, 71_000)
        assertEquals("What is missing stays silent, so that every moment is at its place", 12 * 16_000, across.size)
        assertEquals(listOf(59, 0, 0, 70), listOf(0, 16_000, 175_999, 176_000).map { across[it].toInt() })
        assertEquals("All of it", 100 * 16_000, cut(-5_000, 200_000).size)
    }

    @Test
    fun aFingerFindsTheNextRecording() {
        val night = NightSound.of(emptyList(), listOf(episode(1, 10_000, 30_000), episode(2, 50_000, 60_000)))!!
        assertEquals(20_000L, night.snap(20_000, 5_000))
        assertEquals("Behind its end, there would be nothing to hear of it", 10_000L, night.snap(34_000, 5_000))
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
    fun aPartOfACompressedNightIsCutBetweenBlocks() {
        // Every block says which one it is
        fun numbered(name: String, from: Int, count: Int) = File(folder.root, "$name.aac").apply {
            outputStream().use { for (n in from until from + count) { val size = 60 + n * 7 % 90; it.write(Adts.header(size)); it.write(ByteArray(size) { i -> (if (i % 2 == 0) n / 128 else n % 128).toByte() }) } }
        }
        fun blocks(file: File): List<Int> {
            val bytes = file.readBytes()
            val found = ArrayList<Int>()
            var at = 0
            while (at < bytes.size) {
                val length = (bytes[at + 3].toInt() and 3 shl 11) or (bytes[at + 4].toInt() and 0xFF shl 3) or (bytes[at + 5].toInt() and 0xFF shr 5)
                found += bytes[at + 7] * 128 + bytes[at + 8]
                at += length
            }
            assertEquals("Nothing is cut off", bytes.size, at)
            return found
        }
        // 1000 blocks are 64 seconds
        val parts = listOf(SoundPart(numbered("f", 0, 1000), 0, 64_000), SoundPart(numbered("g", 1000, 1000), 64_000, 128_000))
        fun cut(from: Long, until: Long) = blocks(File(folder.root, "part.aac").also { file -> file.outputStream().use { SoundFile.join(parts, it, from, until) } })
        assertEquals((0 until 2000).toList(), cut(0, 128_000))
        assertEquals("From second 32 on", (500 until 516).toList(), cut(32_000, 33_000))
        assertEquals("Over the border between two files", (984 until 1016).toList(), cut(63_000, 65_000))
        assertEquals("Up to the end", (1984 until 2000).toList(), cut(127_000, 500_000))
    }

    @Test
    fun aFileThatWasCutOffCanStillBeUsed() {
        val file = aac("c", 100, 3)
        java.io.RandomAccessFile(file, "rw").use { it.setLength(it.length() - 20) }
        assertEquals(99 * 64L, SoundFile.millis(file))
        assertEquals(0L, SoundFile.millis(File(folder.root, "empty.aac").apply { createNewFile() }))
    }
}
