package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.audio.Volume
import com.aistudio.snoredetector.afkwd.data.SoundPart
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** "How loud it plays" in CONCEPT.md. */
class VolumeTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** @return how many dB every block is raised by */
    private fun raised(levels: FloatArray) = Volume.plan(levels).map { it * Volume.STEP_DB }

    /** A room at [room] with a snore of a second every four seconds. */
    private fun snoring(room: Float, snore: Float, blocks: Int = 6_000) = FloatArray(blocks) { if (it % 62 < 16) snore else room }

    @Test
    fun aQuietRecordingIsRaisedUntilTheRoomIsASoftHiss() {
        val raised = raised(snoring(room = -60f, snore = -45f))
        assertTrue("A phone hears it 25 to 40 dB weaker than music is recorded", raised.all { it in 28f..32f })
        assertEquals("It doesn't go up and down with every snore", 1, raised.distinct().size)
        assertEquals("Of a very quiet microphone too, but not without limit", 40.6f, raised(snoring(-90f, -70f)).max(), 0.1f)
        assertTrue("A loud recording stays as it is", raised(snoring(-20f, -10f)).all { it == 0f })
    }

    @Test
    fun strongSnoringStaysLouderThanLightSnoring() {
        fun heard(snore: Float) = snore + raised(snoring(-60f, snore)).first()
        assertTrue(heard(-52f) < heard(-45f) && heard(-45f) < heard(-40f))
        assertTrue("But never too loud", heard(-25f) in -16f..-12f)
    }

    @Test
    fun somethingLoudIsRaisedLessAndInTime() {
        val levels = snoring(-60f, -45f).also { for (i in 3_000 until 3_010) it[i] = -15f }
        val raised = raised(levels)
        assertTrue("From its first block on", (3_000 until 3_010).all { levels[it] + raised[it] < -12f })
        assertEquals("A few seconds before it, everything is as always", raised.first(), raised[3_000 - 200], 0f)
        assertEquals("And after it", raised.first(), raised[3_010 + 260], 0f)
        assertTrue("Slowly, so that nobody hears it", raised.zipWithNext { a, b -> abs(a - b) }.max() < 1.6f)
    }

    @Test
    fun aSilentRecordingStaysSilent() {
        assertTrue(raised(FloatArray(500) { Volume.SILENT }).all { it == 0f })
        assertEquals(0, Volume.plan(FloatArray(0)).size)
        val room = FloatArray(1_000) { if (it < 300) Volume.SILENT else -60f }
        assertTrue("What was silent says nothing about the room", raised(room).last() in 28f..32f)
    }

    /** A block with one channel, which was compressed with this [gain]. */
    private fun block(gain: Int, rest: Int = 0x55) = ByteArray(100) { rest.toByte() }.also {
        it[0] = (gain shr 7).toByte()
        it[1] = (gain and 0x7F shl 1 or 1).toByte()
    }

    private fun aac(name: String, blocks: List<ByteArray>) =
        File(folder.root, "$name.aac").apply { outputStream().use { for (block in blocks) { it.write(Adts.header(block.size)); it.write(block) } } }

    @Test
    fun aCompressedRecordingOnlyGetsOtherGains() {
        val other = block(120).also { it[0] = 0xC0.toByte() }
        val blocks = List(700) { if (it % 62 < 16) block(150) else block(140) } + listOf(other)
        val file = aac("night", blocks)
        val steps = Volume.plan(Adts.levels(file))
        assertTrue(steps.first() > 10)
        val copy = File(folder.root, "copy.aac")
        SoundFile.raise(file, copy)
        assertEquals("Every moment is where it was", file.length(), copy.length())
        val expected = aac("expected", blocks.mapIndexed { i, it -> if (it === other) it else block((if (i % 62 < 16) 150 else 140) + steps[i]) })
        assertArrayEquals("Only the eight bits of the gain change, and nothing in a block of another kind", expected.readBytes(), copy.readBytes())
        val saved = File(folder.root, "saved.aac").apply { outputStream().use { SoundFile.join(listOf(SoundPart(file, 0, SoundFile.millis(file))), it, isForPeople = true) } }
        assertArrayEquals("A saved recording is as loud as a played one", expected.readBytes(), saved.readBytes())
    }

    /** What was measured while recording is exact. The gain of a block says too little about it. */
    @Test
    fun theLevelOfEveryBlockIsStoredWhileRecording() {
        val levels = List(500) { if (it % 62 < 16) -41.5f else -68.25f }
        // All were compressed with the same gain
        val file = File(folder.root, "new.aac").apply { outputStream().use { for (level in levels) { it.write(Adts.header(100, level)); it.write(block(150)) } } }
        assertEquals(levels, Adts.levels(file).toList())
        val copy = File(folder.root, "copy.aac").also { SoundFile.raise(file, it) }
        val steps = Volume.plan(levels.toFloatArray())
        assertTrue("${steps.toSet()}", steps.first() > 17)
        assertEquals("Another encoder would have needed other gains", steps.toList(), blocks(copy).map { (it[0].toInt() and 1 shl 7 or (it[1].toInt() and 0xFF shr 1)) - 150 })
        // Other apps get a file as any encoder makes it
        val saved = File(folder.root, "saved.aac").apply { outputStream().use { SoundFile.join(listOf(SoundPart(file, 0, SoundFile.millis(file))), it, isForPeople = true) } }
        assertArrayEquals(Adts.header(100), saved.readBytes().copyOf(7))
        assertEquals("With the same sound", blocks(copy).map { it.toList() }, blocks(saved).map { it.toList() })
        // A silent block, and one that is too loud for the scale
        assertArrayEquals(Adts.header(100, -120f).toList().subList(0, 3).toByteArray(), Adts.header(100).copyOf(3))
        assertEquals(listOf(0f, -127.875f), listOf(3f, -200f).map { level -> File(folder.root, "one.aac").apply { writeBytes(Adts.header(100, level) + block(150)) }.let { Adts.levels(it).single() } })
    }

    private fun blocks(file: File): List<ByteArray> = ArrayList<ByteArray>().also { all -> Adts.forEachFrame(file) { input, _, length -> all += ByteArray(length).also { input.read(it) }; true } }

    @Test
    fun aRecordingWithoutCompressionIsRaisedToo() {
        fun tone(amplitude: Int, seconds: Int) = ShortArray(seconds * 16_000) { (amplitude * sin(it * 0.1)).toInt().toShort() }
        val sound = PcmFile(folder.root, "clip").apply { write(tone(40, 20)); write(tone(20_000, 2)); write(tone(40, 20)) }
        val copy = File(folder.root, "copy.wav")
        SoundFile.raise(sound.file, copy)
        val before = sound.file.samples()
        val after = copy.samples()
        assertEquals(before.size, after.size)
        fun loudest(samples: ShortArray, second: Int) = (second * 16_000 until (second + 1) * 16_000).maxOf { abs(samples[it].toInt()) }
        assertTrue("${loudest(after, 5)}", loudest(after, 5) > 25 * loudest(before, 5))
        assertTrue("${loudest(after, 21)}", loudest(after, 21) < 26_000)
        assertTrue("Without a jump between two blocks", (1 until 16_000 * 18).maxOf { abs(after[it] - after[it - 1]) } < 500)
    }
}
