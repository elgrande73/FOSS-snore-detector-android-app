package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.data.EntrySound
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.quietBetween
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
    private fun part(from: Long, to: Long, isWhole: Boolean = false) = SoundPart(file(), from, to, isOfWholeNight = isWhole)
    private fun whole(vararg parts: Pair<Long, Long>) = SessionRecording(parts.first().first, parts.map { (from, to) -> part(from, to, isWhole = true) })
    private fun episodes(vararg parts: Pair<Long, Long>) = SessionRecording(parts.first().first, parts.map { (from, to) -> part(from, to) }, isWhole = false)
    private fun event(id: Int, from: Long, to: Long) = SnoreEvent(id, from, (to - from) / 1000.0, 50f)
    private fun night(recordings: List<SessionRecording>, vararg events: SnoreEvent) =
        NightSound.of(recordings, events.toList(), events.mapNotNull { event -> event.soundIn(recordings)?.let { event.id to it } }.toMap())
    private val EntrySound.ranges get() = parts.map { it.startMillis..it.endMillis }

    @Test
    fun withoutAWholeNightWhatWasRecordedCanBeHeard() {
        val night = night(listOf(episodes(10_000L to 30_000L, 50_000L to 60_000L)), event(2, 51_000, 59_000), event(1, 11_000, 29_000), event(3, 81_000, 89_000))!!
        assertEquals(listOf(10_000L..30_000L, 50_000L..60_000L), night.ranges)
        assertFalse(night.isWholeNight)
        assertTrue(night.covers(30_000) && !night.covers(40_000))
        assertTrue("The line stands a bit before the first sound", night.covers(49_700) && !night.covers(49_000))
        assertNull("Nothing was recorded", night(emptyList(), event(3, 81_000, 89_000)))
    }

    /** The recording mode can change while monitoring. */
    @Test
    fun aWholeNightNeedsNoOtherRecordingsExceptBeforeItWasSwitchedOn() {
        val recordings = listOf(whole(20_000L to 50_000L, 50_000L to 80_000L), episodes(5_000L to 9_000L, 15_000L to 25_000L))
        val night = night(recordings, event(1, 6_000, 8_000), event(2, 16_000, 24_000), event(4, 60_000, 70_000))!!
        assertEquals("No moment is heard twice", listOf(5_000L..9_000L, 15_000L..20_000L, 20_000L..50_000L, 50_000L..80_000L), night.parts.map { it.startMillis..it.endMillis })
        assertEquals("To the eye it is one recording", listOf(5_000L..9_000L, 15_000L..80_000L), night.ranges)
        assertTrue(night.isWholeNight)
        assertEquals(5_000L, night.start)
    }

    @Test
    fun aNightStartsWithTheFirstSnoringAndGoesOnWhereTheLineIs() {
        val night = night(listOf(whole(0L to 100_000L)), event(1, 41_000, 49_000))!!
        assertEquals(40_000L, night.start)
        assertEquals(7_000L, night.playFrom(7_000))
        assertEquals("From the beginning again after the end", 40_000L, night.playFrom(100_000))
    }

    @Test
    fun anEpisodeIsHeardFromWhateverWasRecordedInItsTime() {
        val night = whole(0L to 100_000L, 100_000L to 200_000L)
        val inside = event(7, 20_000, 30_000).soundIn(listOf(night))!!
        assertEquals("With a second before and after it", listOf(night.parts[0].between(19_000, 31_000)), inside.parts)
        assertEquals("The file itself begins earlier", 0L, inside.parts.single().fileStartMillis)
        assertEquals("Over the border between two files", listOf(night.parts[0].between(94_000, 100_000), night.parts[1].between(100_000, 106_000)), event(7, 95_000, 105_000).soundIn(listOf(night))!!.parts)
        assertEquals("As far as there is something", 200_000L, event(7, 190_000, 210_000).soundIn(listOf(night))!!.endMillis)
        assertNull(event(7, 300_000, 310_000).soundIn(listOf(night)))
    }

    /** Recordings belong to a time. With other settings the episodes are different ones, but nothing is lost. */
    @Test
    fun recordingsStayWhenTheEpisodesChange() {
        val recorded = listOf(episodes(10_000L to 40_000L, 80_000L to 100_000L))
        assertEquals("Two episodes that are one now", listOf(10_000L..40_000L, 80_000L..100_000L), event(1, 11_000, 99_000).soundIn(recorded)!!.ranges)
        assertEquals("Only a part of what was recorded", listOf(19_000L..31_000L), event(1, 20_000, 30_000).soundIn(recorded)!!.ranges)
        assertEquals("Longer than what was recorded", listOf(80_000L..100_000L), event(1, 60_000, 140_000).soundIn(recorded)!!.ranges)
        assertNull("Only found afterwards", event(1, 50_000, 70_000).soundIn(recorded))
        // What does not count any more can still be heard
        assertEquals(listOf(10_000L..40_000L), recorded.quietBetween(0, 79_000)!!.ranges)
        assertEquals("From where the episode is over now", listOf(32_000L..40_000L), recorded.quietBetween(30_000, 79_000)!!.ranges)
    }

    @Test
    fun theEdgeOfARecordingIsNoTimeWithoutSnoring() {
        val recorded = listOf(episodes(10_000L to 40_000L, 80_000L to 100_000L))
        assertNull(recorded.quietBetween(39_000, 81_000))
        // The times of entries are rounded, and those of stored sounds up to a tenth of a second too early
        assertNull(recorded.quietBetween(38_300, 81_600))
        assertNull("Nothing between two episodes that follow each other closely", recorded.quietBetween(39_000, 40_000))
        assertEquals("Of a whole night, everything can be heard", listOf(39_000L..81_000L), listOf(whole(0L to 100_000L)).quietBetween(39_000, 81_000)!!.ranges)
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

        // Nobody wants to wait for the next sound in a file. So it has what playing in the app has
        fun heard(from: Long, until: Long) = File(folder.root, "heard.wav").also { file -> file.outputStream().use { SoundFile.join(parts, it, from, until, isForPeople = true) } }.samples()
        val seconds = heard(59_000, 71_000).toList().chunked(16_000).map { it.distinct().single().toFloat() }
        assertEquals("The last second of the first file and the first one of the second", 2, seconds.size)
        assertTrue("Loud enough to be listened to, $seconds", seconds[0] > 10 * 59 && seconds[1] > 10 * 70)
        assertEquals("Without the ten seconds that are missing", 90 * 16_000, heard(-5_000, 200_000).size)
    }

    @Test
    fun aFingerFindsTheNextRecording() {
        val night = night(listOf(episodes(10_000L to 30_000L, 50_000L to 60_000L)), event(1, 11_000, 29_000), event(2, 51_000, 59_000))!!
        assertEquals(20_000L, night.snap(20_000, 5_000))
        assertEquals("Behind its end, there would be nothing to hear of it", 10_000L, night.snap(34_000, 5_000))
        assertEquals("Too far away", 40_000L, night.snap(40_000, 5_000))
        assertEquals(50_000L, night.snap(46_000, 5_000))
    }

    @Test
    fun recordingsOfVersionOneKnowTheirLengthFromTheFile() {
        val clip = PcmFile(folder.root, "clip").apply { write(ShortArray(5 * 16_000)) }
        val old = SnoreEvent(7, 100_000, 2.5, 60f, audioFilePath = clip.file.path)
        assertEquals(listOf(SoundPart(clip.file, 100_000, 105_000)), old.soundIn(emptyList())!!.parts)
        assertEquals(listOf(100_000L..105_000L), night(emptyList(), old)!!.ranges)
        assertNull(old.copy(audioFilePath = null).soundIn(emptyList()))
        assertNull("The file is gone", old.copy(audioFilePath = clip.file.path + "x").soundIn(emptyList()))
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
