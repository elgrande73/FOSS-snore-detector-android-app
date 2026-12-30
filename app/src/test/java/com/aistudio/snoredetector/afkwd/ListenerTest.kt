package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.judgedBy
import com.aistudio.snoredetector.afkwd.dsp.AudioHistory
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EarWindows
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.Opinion
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import com.aistudio.snoredetector.afkwd.dsp.Yamnet
import com.aistudio.snoredetector.afkwd.dsp.missing
import kotlin.math.abs
import kotlin.math.log10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules in "Who listens" of CONCEPT.md. */
class ListenerTest {
    private fun sound(tenths: Int, network: Int?, classic: Int = 80, series: Int = 5, word: SoundWord? = null) =
        TracePoint(tenths * 100L, 1f, 15f, classic.toFloat(), series, null, hearing = network?.let { Hearing(it, word) })

    @Test
    fun togetherTheNetworkCountsTwice() {
        fun judge(listener: Listener, ear: Opinion?) = listener.judge(Opinion(50, 1), ear)
        assertEquals(Opinion(50, 1), judge(Listener.CLASSIC, Opinion(96, 10)))
        assertEquals(Opinion(96, 10), judge(Listener.TRAINED_EAR, Opinion(96, 10)))
        assertEquals(Opinion((2 * 96 + 50) / 3, 7), judge(Listener.TOGETHER, Opinion(96, 10)))
        for (listener in Listener.entries) assertEquals("Nobody but Classic has heard it", Opinion(50, 1), judge(listener, null))
        // 54 and 2 are missed by a little, and stay that way
        assertEquals(Opinion(54, 2), Listener.TOGETHER.judge(Opinion(44, 2), Opinion(60, 3)))
        assertEquals(Opinion(55, 3), Listener.TOGETHER.judge(Opinion(45, 1), Opinion(60, 4)))
    }

    @Test
    fun theNetworkCountsWhatItTakesForSnoringInARow() {
        fun rows(vararg sounds: TracePoint) = sounds.toList().judgedBy(Listener.TRAINED_EAR).map { it.series }
        assertEquals("Up to ten seconds from one start to the next", listOf(3, 3, 3), rows(sound(0, 90), sound(100, 55), sound(200, 70)))
        assertEquals("Not one tenth more", listOf(1, 2, 2), rows(sound(0, 90), sound(101, 90), sound(150, 90)))
        assertEquals("What is no snoring doesn't count, and doesn't end the row", listOf(2, 1, 2), rows(sound(0, 90), sound(40, 54), sound(80, 90)))
        assertEquals("The network has not heard one of them", listOf(2, 5, 2), rows(sound(0, 90), sound(40, null), sound(80, 90)))
        assertEquals("More than ten make no difference", List(14) { 10 }, rows(*Array(14) { sound(it * 40, 90) }))
        assertEquals("In contrast to Classic, they need not be alike", listOf(4, 4, 4, 4), rows(*Array(4) { sound(it * 40, 60 + it * 10, series = 1) }))
    }

    @Test
    fun aNightCanChangeFromOneToTheOtherAndBack() {
        val sounds = List(30) { sound(it * 45, network = if (it % 7 == 3) null else 30 + it * 2, classic = 90 - it * 2, series = 1 + it % 9) }
        for (first in Listener.entries) for (second in Listener.entries) {
            assertEquals("$first, $second", sounds.judgedBy(second), sounds.judgedBy(first).judgedBy(second))
        }
        assertEquals(sounds.map { it.likeness to it.series }, sounds.judgedBy(Listener.TOGETHER).judgedBy(Listener.CLASSIC).map { it.likeness to it.series })
    }

    @Test
    fun theReasonComesFromWhoeverHasJudged() {
        val hum = sound(0, network = 20, classic = 40, word = SoundWord.TALKING).copy(flaw = Rejection.VOICE)
        assertEquals(Rejection.VOICE, hum.missing(DetectionConfig(listener = Listener.CLASSIC)))
        assertEquals(Rejection.UNLIKE_SNORE, hum.missing(DetectionConfig(listener = Listener.TOGETHER)))
        assertEquals("Only Classic has heard it", Rejection.VOICE, hum.copy(hearing = null).missing(DetectionConfig(listener = Listener.TOGETHER)))
    }

    private fun scores(vararg kinds: Pair<Int, Float>) = FloatArray(Yamnet.CLASSES).also { for ((kind, score) in kinds) it[kind] = score }

    @Test
    fun theScoreForSnoringBecomesALikeness() {
        val likeness = listOf(0f to 0, 0.0001f to 10, 0.0914f to 54, 0.0916f to 55, 0.5f to 84, 1f to 100, 1.2f to 100)
        for ((score, percent) in likeness) assertEquals("$score", percent, Yamnet.hearing(scores(38 to score)).likeness)
    }

    @Test
    fun aWordNeedsToBeSureAndLouderThanEverythingElse() {
        fun word(vararg kinds: Pair<Int, Float>) = Yamnet.hearing(scores(*kinds)).word
        assertEquals(SoundWord.TALKING, word(0 to 0.71f))
        assertNull("Not sure enough", word(0 to 0.69f))
        assertEquals(SoundWord.COUGHING, word(42 to 0.5f, 0 to 0.4f))
        assertEquals("A sneeze", SoundWord.COUGHING, word(44 to 0.6f))
        assertEquals(SoundWord.BREATHING, word(36 to 0.3f))
        assertEquals("A fan", SoundWord.NOISE, word(406 to 0.8f))
        assertEquals("Rustling", SoundWord.MOVEMENT, word(467 to 0.5f))
        assertNull("It is a snore above all", word(36 to 0.4f, 38 to 0.5f))
        assertNull("There is no word for a cat, but talking is not what the network heard", word(0 to 0.75f, 76 to 0.8f))
        assertEquals("It hears a little music in everything", SoundWord.BREATHING, word(36 to 0.28f + 0.02f, 132 to 0.29f))
        assertNull(word(36 to 0.3f, 132 to 0.31f))
        assertNull("Nothing at all", word())
    }

    /** Every position is part of exactly one kind at most, or two words could claim the same sound. */
    @Test
    fun noKindOfSoundHasTwoWords() {
        val words = (0 until Yamnet.CLASSES).map { Yamnet.hearing(scores(it to 1f)).word }
        assertEquals(mapOf(SoundWord.TALKING to 22, SoundWord.BREATHING to 5, SoundWord.COUGHING to 4), words.filterNotNull().groupingBy { it }.eachCount().filterKeys { it <= SoundWord.COUGHING })
        assertNull("Snoring itself", words[38])
    }

    private fun covered(from: Long, to: Long) = EarWindows.starts(from, to).also { starts ->
        assertTrue("Without a hole", starts.zipWithNext().all { (a, b) -> b - a in 1..EarWindows.SIZE })
        assertTrue("With a little of the room before and after", starts.first() <= from - 799 && starts.last() + EarWindows.SIZE >= to + 799)
        assertTrue("In the middle", abs((starts.first() + starts.last() + EarWindows.SIZE) - (from + to)) <= 1)
    }

    @Test
    fun windowsCoverASoundSideBySide() {
        assertEquals(1, covered(20_000, 24_000).size)
        assertEquals("As long as one window", 1, covered(20_000, 34_000).size)
        assertEquals(2, covered(20_000, 34_001).size)
        assertEquals("The longest sound", 11, covered(0, 160_000).size)
    }

    /** The loudness of a phone's microphone must not matter. */
    @Test
    fun theRoomAlwaysHasTheSameLevel() {
        for (gain in listOf(-6.0, 0.0, 12.0)) {
            val samples = TestSounds(20.0).snore(5.0).samples(gain)
            val audio = AudioHistory(20).also { it.add(samples, samples.size, 20_000) }
            val room = (30.0 - 112.35 + gain).toFloat()
            val quiet = EarWindows.cut(audio, 9_000, 10_000, room).first()
            assertEquals("$gain", -60.0, 10 * log10(quiet.sumOf { it * it.toDouble() } / quiet.size), 1.0)
        }
        val loud = AudioHistory(5).also { it.add(ShortArray(80_000) { 30_000 }, 80_000, 5_000) }
        assertTrue("Never more than the network knows", EarWindows.cut(loud, 1_000, 2_000, -80f).flatMap { it.toList() }.all { it == 1f })
    }

    @Test
    fun aSoundAtTheEdgeOfWhatIsThereIsHeardAllTheSame() {
        val audio = AudioHistory(5).also { it.add(ShortArray(16_000) { it.toShort() }, 16_000, 1_000) }
        assertEquals("Moved, not cut", 1, EarWindows.cut(audio, 0, 200, -60f).size)
        assertEquals(15_600, EarWindows.cut(audio, 900, 1_000, -60f).single().size)
        assertEquals("Less than a window", 0, EarWindows.cut(AudioHistory(5).also { it.add(ShortArray(8_000), 8_000, 500) }, 0, 200, -60f).size)
    }
}
