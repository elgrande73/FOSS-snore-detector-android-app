package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.CriterionResult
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
    fun aLongSeriesIsNeverInterrupted() {
        val result = detect(TestSounds(300.0).snoring(10.0, 295.0).samples())
        val expected = result.sounds.size
        assertTrue("$expected sounds", expected in 62..70)
        assertEquals(expected, result.snores.size)
        assertTrue("The last one knows how long it has been going on", result.sounds.last().series in expected - 3..expected)
        assertEquals(result.sounds.map { it.startMillis }.sorted(), result.sounds.map { it.startMillis })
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
        assertEquals(1, sound.series)
        assertTrue(detect(once, config.copy(minSeries = 1)).sounds.single().isSnore)
    }

    /** Runs [samples] and notes when each snore was confirmed, in seconds. */
    private fun confirmations(samples: ShortArray, config: DetectionConfig = this.config): List<Pair<Double, Int>> {
        val detector = SnoreDetector(config)
        val buffer = ShortArray(1024)
        val times = ArrayList<Pair<Double, Int>>()
        for (from in 0..samples.size - 1024 step 1024) {
            samples.copyInto(buffer, 0, from, from + 1024)
            detector.process(buffer, 1024, (from + 1024) * 1000L / TestSounds.RATE)
            detector.takeSnores().size.let { if (it > 0) times += from / 16000.0 to it }
        }
        return times
    }

    @Test
    fun nothingWaitsOnceTheSeriesIsLongEnough() {
        val samples = TestSounds(60.0).snore(20.0).snore(24.0).snore(28.0).snore(32.0).samples()
        for ((inARow, lastStart) in listOf(1 to 20.0, 2 to 24.0, 3 to 28.0, 4 to 32.0)) {
            val (time, count) = confirmations(samples, config.copy(minSeries = inARow)).first()
            // 1.3 s of snoring, and a quarter of a second until it is certain that it is over
            assertEquals("$inARow in a row", lastStart + 1.55, time, 0.25)
            assertEquals("All of them count at once", inARow, count)
        }
        assertEquals("From then on every snore counts at once", listOf(3, 1), confirmations(samples).map { it.second })
    }

    @Test
    fun aSeriesEndsWhenNothingSimilarComesInTime() {
        assertEquals(3, detect(TestSounds(60.0).snore(10.0).snore(19.5).snore(29.0).samples()).snores.size)
        val late = detect(TestSounds(60.0).snore(10.0).snore(20.5).snore(31.0).samples())
        assertTrue(late.snores.isEmpty())
        assertEquals(listOf(1, 1, 1), late.sounds.map { it.series })
        // A single creak in between changes nothing
        assertEquals(3, detect(TestSounds(60.0).snore(10.0).hum(13.0, 0.4).snore(16.0).snore(22.0).samples()).snores.size)
    }

    @Test
    fun everySoundThatMeetsAllThreeCriteriaIsASnoreAndNoOther() {
        val samples = TestSounds(180.0).snoring(5.0, 40.0).speech(45.0, 80.0).snore(85.0).snoring(100.0, 130.0, level = 40.0).snoring(135.0, 178.0, period = 7.0).samples()
        var checked = 0
        for (loudness in listOf(6f, 9f, 14f)) for (likeness in listOf(20f, 55f, 85f)) for (series in 1..6) {
            val config = DetectionConfig(loudness, likeness, series)
            for (sound in detect(samples, config).sounds) {
                val results = listOf(
                    CriterionResult(Criterion.LOUDNESS, sound.loudness, loudness), CriterionResult(Criterion.LIKENESS, sound.likeness, likeness),
                    CriterionResult(Criterion.REPETITION, sound.series.toFloat(), series.toFloat())
                )
                assertEquals("$config: $results", results.all { it.isMet }, sound.isSnore)
                // What the user reads agrees with that: the shown number is only as high as the limit if that was reached
                assertEquals(results.map { it.isMet }, results.map { it.measured.toInt() >= it.threshold.toInt() })
                checked++
            }
        }
        assertTrue("$checked sounds", checked > 1000)
    }

    /** What "Try other settings" promises, above all for a night in which nothing was found. */
    @Test
    fun tryingOtherSettingsFindsExactlyWhatTheyWouldHaveFound() {
        val samples = TestSounds(180.0).snoring(5.0, 40.0).speech(45.0, 80.0).snore(85.0).snoring(100.0, 130.0, level = 40.0).snoring(135.0, 178.0, period = 7.0).samples()
        val strict = DetectionConfig(24f, 90f, 6)
        val night = detect(samples, strict)
        assertTrue("Nothing was found", night.snores.isEmpty())
        val stored = TraceCodec.decode(TraceCodec.encode(Trace(0, night.sounds.map { TracePoint.of(it, strict) }, listOf(30f))))!!
        var found = 0
        for (loudness in listOf(6f, 7f, 9f, 12f, 14f, 20f)) for (likeness in listOf(20f, 35f, 55f, 60f, 85f)) for (series in 1..6) {
            val tried = DetectionConfig(loudness, likeness, series)
            val snores = detect(samples, tried).snores.map { it.startMillis / 100 }
            assertEquals("$tried", snores, stored.points.filter { it.meets(tried) }.map { it.timeMillis / 100 })
            found += snores.size
        }
        assertTrue("$found snores", found > 1000)
    }

    @Test
    fun aLimitThatIsLoweredCountsTheLastSoundsAtOnce() {
        val detector = SnoreDetector(config.copy(minSeries = 4))
        val samples = TestSounds(20.0).snore(5.0).snore(9.0).samples()
        val buffer = ShortArray(1024)
        fun listen(until: Double) {
            for (from in 0..(until * TestSounds.RATE).toInt() - 1024 step 1024) {
                samples.copyInto(buffer, 0, from, from + 1024)
                detector.process(buffer, 1024, (from + 1024) * 1000L / TestSounds.RATE)
            }
        }
        listen(12.0)
        assertTrue(detector.takeSnores().isEmpty())
        detector.config = config.copy(minSeries = 2)
        detector.process(ShortArray(1024), 1024, 12_100)
        assertEquals(2, detector.takeSnores().size)
        assertTrue(detector.lastSound!!.isSnore)
        // Nothing is counted twice
        detector.config = config.copy(minSeries = 1)
        detector.process(ShortArray(1024), 1024, 12_200)
        assertTrue(detector.takeSnores().isEmpty())
    }

    @Test
    fun everyCriterionIsRespected() {
        val samples = TestSounds(60.0).snoring(10.0, 58.0).samples()
        assertEquals(Rejection.TOO_QUIET, detect(samples, config.copy(minLoudness = 40f)).sounds[3].rejection(config.copy(minLoudness = 40f)))
        assertTrue(detect(samples, config.copy(minLikeness = 101f)).snores.isEmpty())
        assertTrue(detect(samples, config.copy(minSeries = 20)).snores.isEmpty())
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
