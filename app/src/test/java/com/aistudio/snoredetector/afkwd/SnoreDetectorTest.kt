package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LevelScale
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SnoreDetector
import com.aistudio.snoredetector.afkwd.dsp.SnoreLikeness
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.dsp.rejection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnoreDetectorTest {
    private val config = DetectionConfig()

    private class Result(val sounds: List<Sound>, val roomDb: Float) {
        val snores get() = sounds.filter { it.isSnore }
    }

    private fun detect(samples: ShortArray, config: DetectionConfig = this.config, block: Int = 1024): Result {
        val detector = SnoreDetector(config)
        val sounds = ArrayList<Sound>()
        val buffer = ShortArray(block)
        for (from in 0..samples.size - block step block) {
            samples.copyInto(buffer, 0, from, from + block)
            detector.process(buffer, block, (from + block) * 1000L / TestSounds.RATE)
            sounds += detector.takeSettled()
        }
        detector.finish()
        return Result(sounds + detector.takeSettled(), LevelScale.toDecibels(detector.roomLevel, detector.hiss.correction))
    }

    @Test
    fun regularSnoringIsDetected() {
        val result = detect(TestSounds(60.0).snoring(10.0, 58.0).samples())
        assertTrue("${result.snores.size} of 12", result.snores.size >= 11)
        assertTrue(result.sounds.all { it.isSnore })
        val snore = result.snores[3]
        assertTrue("Length ${snore.seconds}", snore.seconds in 0.9f..1.7f)
        assertTrue("Loudness ${snore.loudness}", snore.loudness in 14f..26f)
        assertTrue("Level ${snore.averageLevel}", LevelScale.toDecibels(snore.averageLevel, 0f) in 44f..56f)
    }

    @Test
    fun theSensitivityOfTheMicrophoneChangesNothing() {
        val sounds = TestSounds(60.0).snoring(10.0, 58.0, level = 55.0)
        val normal = detect(sounds.samples())
        for (gain in listOf(-8.0, 10.0, 20.0)) {
            val other = detect(sounds.samples(gain))
            assertEquals("$gain dB", normal.snores.size, other.snores.size)
            assertEquals("$gain dB", normal.roomDb, other.roomDb, 1.5f)
        }
    }

    @Test
    fun aQuietBedroomReadsAboutThirtyDecibelsWhateverRumblesBelowHearing() {
        assertEquals(30f, detect(TestSounds(40.0).samples()).roomDb, 1.5f)
        assertEquals(30f, detect(TestSounds(40.0).rumble(55.0).samples()).roomDb, 2f)
        assertEquals("After noise suppression", 28f, detect(ShortArray(16000 * 40)).roomDb, 0f)
    }

    @Test
    fun speechIsNotSnoring() {
        val result = detect(TestSounds(90.0).speech(10.0, 88.0).samples())
        assertTrue("Speech was not heard at all", result.sounds.size > 10)
        assertEquals(emptyList<Sound>(), result.snores)
    }

    @Test
    fun hummingIsNotSnoring() {
        val sounds = TestSounds(60.0)
        for (i in 0 until 12) sounds.hum(8.0 + i * 4, 1.5)
        val result = detect(sounds.samples())
        assertTrue(result.sounds.size >= 10)
        assertEquals(emptyList<Sound>(), result.snores)
        assertTrue(result.sounds.count { it.rejection(config) == Rejection.VOICE } >= 10)
    }

    @Test
    fun aFanBecomesPartOfTheRoom() {
        val result = detect(TestSounds(120.0).fan(30.0, 45.0).snoring(70.0, 118.0, level = 62.0).samples())
        assertEquals("The hiss from before the fan is remembered", 45f, result.roomDb, 3f)
        assertTrue(result.sounds.filter { it.startMillis < 65_000 }.none { it.isSnore })
        assertTrue("${result.snores.size}", result.snores.size >= 10)
    }

    @Test
    fun aSingleSnoreLikeSoundNeedsToComeBack() {
        val once = TestSounds(60.0).snore(20.0).samples()
        val sound = detect(once).sounds.single()
        assertEquals(Rejection.NOT_REPEATED, sound.rejection(config))
        assertEquals(0, sound.repeats)
        assertTrue(detect(once, config.copy(minRepeats = 0)).sounds.single().isSnore)
    }

    @Test
    fun everyCriterionIsRespected() {
        val samples = TestSounds(60.0).snoring(10.0, 58.0).samples()
        assertEquals(Rejection.TOO_QUIET, detect(samples, config.copy(minLoudness = 40f)).sounds[3].rejection(config.copy(minLoudness = 40f)))
        assertTrue(detect(samples, config.copy(minLikeness = 101f)).snores.isEmpty())
        assertTrue(detect(samples, config.copy(minRepeats = 20)).snores.isEmpty())
    }

    @Test
    fun theResultDoesNotDependOnTheBlockSize() {
        val samples = TestSounds(40.0).snoring(8.0, 38.0).samples()
        val big = detect(samples, block = 1024).sounds
        val small = detect(samples, block = 160).sounds
        assertEquals(big.map { it.seconds to it.isSnore }, small.map { it.seconds to it.isSnore })
        assertTrue(big.zip(small).all { (a, b) -> a.startMillis - b.startMillis in -40..40 })
    }

    @Test
    fun likenessLosesPointsForWhatSpeaksAgainstASnore() {
        val snore = SoundMeasures(levelChange = 1.8f, toneChange = 5f, pitchClarity = 0.45f, deepShare = 0.8f)
        fun total(seconds: Float, loudness: Float, measures: SoundMeasures) = SnoreLikeness.deductions(seconds, loudness, measures).total

        assertEquals(0f, total(1.2f, 20f, snore), 0.01f)
        assertEquals(100f, SnoreLikeness.deductions(1.2f, 20f, snore.copy(levelChange = 8f, toneChange = 30f)).unsteady, 0.01f)
        assertEquals(60f, SnoreLikeness.deductions(1.2f, 20f, snore.copy(pitchClarity = 0.95f)).voice, 0.01f)
        assertEquals(80f, SnoreLikeness.deductions(6f, 20f, snore).length, 0.01f)
        assertEquals(40f, SnoreLikeness.deductions(0.2f, 20f, snore).length, 0.01f)
        // The same thin sound passes when it is loud, but is taken for breathing when it is quiet
        assertEquals(0f, SnoreLikeness.deductions(1.2f, 24f, snore.copy(deepShare = 0.2f)).breathing, 0.01f)
        assertEquals(60f, SnoreLikeness.deductions(1.2f, 9f, snore.copy(deepShare = 0.2f)).breathing, 0.01f)
    }
}
