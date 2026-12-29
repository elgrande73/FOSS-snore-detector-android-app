package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.CriterionResult
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LevelScale
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.SnoreLikeness
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.dsp.rejection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt

/** From sound to snores, with artificial sounds. */
class SnoreDetectionTest {
    private val config = DetectionConfig()

    private class Result(val sounds: List<Sound>, val roomDb: Float) {
        val snores get() = sounds.filter { it.isSnore }
    }

    private fun detect(samples: ShortArray, config: DetectionConfig = this.config, block: Int = 1024): Result {
        val monitor = SnoreMonitor(config, recordsEpisodes = false)
        val buffer = ShortArray(block)
        for (from in 0..samples.size - block step block) {
            samples.copyInto(buffer, 0, from, from + block)
            monitor.process(buffer, block, (from + block) * 1000L / TestSounds.RATE)
        }
        return Result(monitor.takeSounds(), monitor.reading.roomDb)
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

    /** What a microphone gives before it gives the room: nothing at first, then it fades in, maybe with a click. */
    private class Start(val silence: Double, val fade: Double = 0.0, val click: Double = 0.0) {
        fun of(samples: ShortArray) = ShortArray(samples.size) { i ->
            val passed = i.toDouble() / TestSounds.RATE - silence
            if (passed < 0) 0
            else (samples[i] * minOf(1.0, if (fade > 0) passed / fade else 1.0) + click * exp(-passed / 0.03) * cos(2 * PI * 90 * passed)).roundToInt().coerceIn(-32768, 32767).toShort()
        }

        override fun toString() = "$silence s of silence, faded in for $fade s, click $click"
    }

    private val starts = listOf(
        Start(0.0), Start(0.1), Start(0.1, fade = 0.05), Start(0.03, fade = 0.3), Start(0.4, fade = 0.2), Start(0.05, click = 3000.0), Start(0.3, fade = 0.1, click = 800.0),
        Start(2.0), Start(3.5, fade = 0.2) // Bluetooth
    )

    @Test
    fun theMicrophoneStartsWithoutASound() {
        for (level in listOf(30.0, 36.0, 42.0, 50.0)) {
            val room = TestSounds(40.0, level).samples()
            for (start in starts) {
                val result = detect(start.of(room))
                assertEquals("$level dB, $start", emptyList<Long>(), result.sounds.map { it.startMillis })
                assertEquals("$level dB, $start", detect(room).roomDb, result.roomDb, 0.5f)
            }
        }
    }

    /** For example while another app has the microphone. */
    @Test
    fun aMicrophoneThatStartsAgainHasNoSoundEither() {
        val samples = TestSounds(60.0, room = 40.0).snore(39.0, level = 60.0).samples()
        samples.fill(0, 20 * 16_000, 23 * 16_000)
        fun sounds(restarts: Boolean): List<Long> {
            val monitor = SnoreMonitor(config, recordsEpisodes = false)
            for (from in 0..samples.size - 1024 step 1024) {
                if (restarts && from >= 23 * 16_000 && from < 23 * 16_000 + 1024) monitor.restart()
                monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) * 1000L / TestSounds.RATE)
            }
            return monitor.takeSounds().map { it.startMillis / 1000 }
        }
        assertEquals("Only the snore", listOf(39L), sounds(restarts = true))
        assertTrue("What would be heard otherwise", sounds(restarts = false).first() in 20..24)
    }

    @Test
    fun whateverTheStartTheFirstSnoreIsTheFirstRealOne() {
        val snoring = TestSounds(60.0, room = 36.0).snoring(6.0, 58.0, level = 56.0).samples()
        val expected = detect(snoring).snores.map { it.startMillis }
        assertEquals(6_000.0, expected.first().toDouble(), 300.0)
        for (start in starts) assertEquals("$start", expected, detect(start.of(snoring)).snores.map { it.startMillis })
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
        val monitor = SnoreMonitor(config, recordsEpisodes = false)
        val buffer = ShortArray(1024)
        val times = ArrayList<Pair<Double, Int>>()
        for (from in 0..samples.size - 1024 step 1024) {
            samples.copyInto(buffer, 0, from, from + 1024)
            monitor.process(buffer, 1024, (from + 1024) * 1000L / TestSounds.RATE).size.let { if (it > 0) times += from / 16000.0 to it }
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

    /** What the user reads agrees with what counts: the shown number is only as high as the limit if that was reached. */
    @Test
    fun theShownNumbersNeverContradictTheResult() {
        val samples = TestSounds(130.0).snoring(5.0, 40.0).speech(45.0, 80.0).snore(85.0).snoring(100.0, 128.0, level = 40.0).samples()
        for (config in listOf(DetectionConfig(6f, 20f, 1), DetectionConfig(14f, 55f, 3), DetectionConfig(9f, 85f, 2))) for (sound in detect(samples, config).sounds) {
            val results = listOf(CriterionResult(Criterion.LOUDNESS, sound.loudness, config.minLoudness), CriterionResult(Criterion.LIKENESS, sound.likeness, config.minLikeness))
            assertEquals(results.map { it.isMet }, results.map { it.measured.toInt() >= it.threshold.toInt() })
            assertEquals("$config: $results", results.all { it.isMet }, sound.isLikeSnore(config))
            assertTrue("$config: $results", !sound.isSnore || sound.isLikeSnore(config))
        }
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
        for (loudness in listOf(6f, 9f, 14f)) for (likeness in listOf(35f, 55f, 85f)) for (series in listOf(1, 3, 5)) {
            val tried = DetectionConfig(loudness, likeness, series)
            val snores = detect(samples, tried).snores.map { it.startMillis / 100 }
            assertEquals("$tried", snores, stored.points.findEpisodes(tried).flatten().map { it.startMillis / 100 })
            found += snores.size
        }
        assertTrue("$found snores", found > 100)
    }

    @Test
    fun aLimitThatIsLoweredCountsTheLastSoundsAtOnce() {
        val monitor = SnoreMonitor(config.copy(minSeries = 4), recordsEpisodes = false)
        val samples = TestSounds(12.0).snore(5.0).snore(9.0).samples()
        for (from in 0..samples.size - 1024 step 1024) assertTrue(monitor.process(samples.copyOfRange(from, from + 1024), 1024, (from + 1024) / 16L).isEmpty())
        monitor.config = config.copy(minSeries = 2)
        assertEquals(2, monitor.process(ShortArray(1024), 1024, 12_100).size)
        assertTrue(monitor.reading.lastSound!!.isSnore)
        // Nothing is counted twice, and what has counted stays
        monitor.config = config.copy(minSeries = 1)
        assertTrue(monitor.process(ShortArray(1024), 1024, 12_200).isEmpty())
        monitor.config = config.copy(minSeries = 6)
        assertTrue(monitor.process(ShortArray(1024), 1024, 12_300).isEmpty())
        assertEquals(2, monitor.takeEpisodes(all = true).single().episode.snores.size)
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
