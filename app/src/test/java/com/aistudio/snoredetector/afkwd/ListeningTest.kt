package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.AudioHistory
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Ear
import com.aistudio.snoredetector.afkwd.dsp.EarWindows
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Listens to artificial nights together with something that takes the place of the network. */
class ListeningTest {
    /** Answers later, as the network does, and sometimes in another order. */
    private class LateEar(private val delay: Int = 3, private val answer: (Int, List<FloatArray>) -> Hearing?) : Ear {
        private val asked = ArrayList<Pair<Int, FutureTask<Hearing?>>>()
        private var number = 0
        var step = 0

        override fun listen(windows: List<FloatArray>): Future<Hearing?> {
            val index = number++
            return FutureTask { answer(index, windows) }.also { asked += step + delay + index % 5 * 4 to it }
        }

        fun next() {
            step++
            asked.filter { it.first <= step }.forEach { it.second.run() }
            asked.removeAll { it.first <= step }
        }

        fun finish() = asked.forEach { it.second.run() }
    }

    private class Night(val monitor: SnoreMonitor, private val ear: LateEar? = null) {
        val sounds = ArrayList<Sound>()
        val episodes = ArrayList<Pair<Long, Long>>()

        /** How far the dashboard was behind each sound, in seconds. */
        val delays = ArrayList<Double>()

        fun play(samples: ShortArray, change: (Double) -> Unit = {}) = apply {
            val buffer = ShortArray(1024)
            for (from in 0..samples.size - 1024 step 1024) {
                samples.copyInto(buffer, 0, from, from + 1024)
                change(from / 16_000.0)
                val now = (from + 1024) / 16L
                monitor.process(buffer, 1024, now)
                ear?.next()
                collect(all = false, now)
            }
            ear?.finish()
            collect(all = true, samples.size / 16L)
        }

        private fun collect(all: Boolean, now: Long) {
            for (update in monitor.takeEpisodes(all)) if (update.isFinished) episodes += update.episode.snores.first().startMillis to update.episode.snores.last().endMillis
            for (sound in monitor.takeSounds()) {
                sounds += sound
                delays += (now - sound.endMillis) / 1000.0
            }
        }

        /** What History knows about it later, counted with [config]. */
        fun stored(config: DetectionConfig): NightTrace {
            val trace = Trace(0, sounds.map { TracePoint.of(it, monitor.config) }, List(10) { 30f })
            val session = MonitoringSession(id = 1, startTime = 0, endTime = 600_000, monitoredMinutes = 10.0, detectionSettings = monitor.config.toSnapshot())
            val events = episodes.map { (first, last) -> SnoreEvent(timestamp = first, durationSeconds = (last - first) / 1000.0, maxDb = 40f, sessionId = 1) }
            return NightTrace.of(listOf(SnoreSession(events, session)), mapOf(1L to TraceCodec.decode(TraceCodec.encode(trace))!!)).with(config)
        }
    }

    /** Snoring of all kinds, and what is none. */
    private val samples by lazy {
        TestSounds(420.0).snoring(10.0, 50.0).snoring(60.0, 100.0, period = 7.0, level = 42.0).speech(110.0, 125.0).snoring(130.0, 170.0, level = 40.0)
            .rustle(180.0, 0.6).rustle(184.0, 1.5).snoring(200.0, 260.0, period = 9.5).hum(270.0, 2.0).hum(275.0, 2.0).hum(280.0, 2.0)
            .snoring(300.0, 340.0, level = 38.0).speech(350.0, 380.0).snore(390.0).snore(415.0).samples()
    }

    /** Has an opinion of its own that has nothing to do with Classic. */
    private fun hearing(index: Int) = Random(index / 6).nextInt(20, 90).let { Hearing((it + Random(index).nextInt(20)).coerceAtMost(100)) }

    @Test
    fun whatIsHeardIsWhatIsStored() {
        val results = HashSet<List<Pair<Long, Long>>>()
        for (listener in Listener.entries) for (preset in DetectionPreset.entries) {
            val config = preset.applyTo(DetectionConfig(listener = listener))
            val ear = LateEar { index, _ -> hearing(index) }
            val night = Night(SnoreMonitor(config, ear = ear), ear).play(samples)
            val stored = night.stored(config)
            assertTrue(stored.isHeardByNetwork)
            assertEquals("$listener, $preset", night.sounds.filter { it.isSnore }.map { it.startMillis / 100 }, stored.points.filter { it.isSnore }.map { it.startMillis / 100 })
            assertEquals("$listener, $preset", night.episodes.map { it.first / 100 }, stored.episodes.map { it.range.first / 100 })
            assertEquals("The numbers too", night.sounds.map { it.likeness.toInt() to it.series }, stored.points.map { it.likeness.toInt() to it.series })
            results += night.episodes
        }
        assertTrue("They find different things: ${results.size}", results.size >= 6)
    }

    /** Whoever was chosen in the night, the others can still be asked afterwards. */
    @Test
    fun theChoiceCanBeMadeAfterwards() {
        val nights = Listener.entries.associateWith { listener ->
            val ear = LateEar { index, _ -> hearing(index) }
            Night(SnoreMonitor(DetectionConfig(listener = listener), ear = ear), ear).play(samples)
        }
        for ((heard, night) in nights) for ((chosen, expected) in nights) {
            val config = DetectionConfig(listener = chosen)
            assertEquals("Heard by $heard, judged by $chosen", expected.stored(config).points, night.stored(config).points)
        }
    }

    @Test
    fun withoutAnAnswerClassicJudges() {
        val classic = Night(SnoreMonitor()).play(samples)
        val snores = classic.sounds.filter { it.isSnore }.map { it.startMillis }
        assertTrue(snores.size > 30)
        val ears = mapOf("It has failed" to LateEar { _, _ -> null }, "It throws" to LateEar { _, _ -> error("broken") }, "It never answers" to LateEar(delay = 1_000_000) { _, _ -> null })
        for ((name, ear) in ears) {
            val night = Night(SnoreMonitor(DetectionConfig(listener = Listener.TOGETHER), ear = ear), ear).play(samples)
            assertEquals(name, snores, night.sounds.filter { it.isSnore }.map { it.startMillis })
            assertTrue(name, night.sounds.all { it.hearing == null })
            val longest = if (name == "It never answers") 21.5 else 2.0
            assertTrue("$name, but the dashboard doesn't wait for long: ${night.delays.max()}", night.delays.max() < longest)
        }
    }

    /** One sound after the other, with [stepsPerWindow] for each window. */
    private class SlowEar(private val stepsPerWindow: Int) : Ear {
        private val asked = ArrayDeque<Pair<FutureTask<Hearing?>, Int>>()
        private var steps = 0

        override fun listen(windows: List<FloatArray>): Future<Hearing?> = FutureTask<Hearing?> { Hearing(80) }.also { asked += it to windows.size * stepsPerWindow }

        fun next() {
            while (asked.firstOrNull()?.first?.isCancelled == true) asked.removeFirst()
            val (answer, needed) = asked.firstOrNull() ?: return
            if (++steps < needed) return
            steps = 0
            asked.removeFirst()
            answer.run()
        }
    }

    /** It needs 12 seconds for the longest sound here. Meanwhile, the next ones wait. */
    @Test
    fun aSlowPhoneHearsEverySound() {
        val ear = SlowEar(stepsPerWindow = 16)
        val monitor = SnoreMonitor(DetectionConfig(listener = Listener.TOGETHER), ear = ear)
        val sounds = ArrayList<Sound>()
        val night = TestSounds(130.0).hum(10.0, 6.0).snoring(20.0, 110.0).samples()
        val buffer = ShortArray(1024)
        for (from in 0..night.size - 1024 step 1024) {
            monitor.process(night.copyInto(buffer, 0, from, from + 1024), 1024, (from + 1024) / 16L)
            ear.next()
            sounds += monitor.takeSounds()
        }
        assertTrue("${sounds.size}", sounds.size > 15)
        assertEquals(emptyList<Long>(), sounds.filter { it.hearing == null }.map { it.startMillis })
    }

    /** A computer that sleeps for a moment must not cost the last sounds of the night. */
    @Test
    fun theLastSoundsStillGetTheirAnswer() {
        val answer = CompletableFuture<Hearing?>()
        val monitor = SnoreMonitor(DetectionConfig(listener = Listener.TRAINED_EAR), ear = { answer })
        val buffer = ShortArray(1024)
        val sounds = TestSounds(13.0).snore(11.0).samples()
        for (from in 0..sounds.size - 1024 step 1024) monitor.process(sounds.copyInto(buffer, 0, from, from + 1024), 1024, (from + 1024) / 16L)
        assertEquals("Not known yet", 0, monitor.takeSounds().size)
        Thread { Thread.sleep(300); answer.complete(Hearing(77)) }.start()
        monitor.takeEpisodes(all = true)
        assertEquals(listOf(77), monitor.takeSounds().map { it.hearing?.likeness })
    }

    @Test
    fun aSoundIsKnownWithinASecond() {
        val ear = LateEar { _, _ -> Hearing(80) }
        val night = Night(SnoreMonitor(ear = ear), ear).play(TestSounds(60.0).snoring(10.0, 50.0, period = 6.0).samples())
        assertTrue("${night.delays}", night.delays.sorted()[night.delays.size / 2] < 1.5)
        assertEquals("As without the network", Night(SnoreMonitor()).play(TestSounds(60.0).snoring(10.0, 50.0, period = 6.0).samples()).sounds.map { it.startMillis }, night.sounds.map { it.startMillis })
    }

    @Test
    fun whoIsChosenWhileMonitoringJudgesAtOnce() {
        val monitor = SnoreMonitor(DetectionConfig(listener = Listener.TRAINED_EAR), ear = { CompletableFuture.completedFuture(Hearing(10)) })
        val night = Night(monitor).play(TestSounds(100.0).snoring(10.0, 90.0).samples()) { second -> if (second >= 60) monitor.config = DetectionConfig() }
        val snores = night.sounds.filter { it.isSnore }
        assertTrue("The network takes nothing for snoring, but Classic does, also what it heard before: ${snores.size}", snores.first().startMillis < 15_000 && snores.size > 15)
        assertEquals("Nothing", 0, Night(SnoreMonitor(DetectionConfig(listener = Listener.TRAINED_EAR), ear = { CompletableFuture.completedFuture(Hearing(10)) })).play(TestSounds(60.0).snoring(10.0, 50.0).samples()).sounds.count { it.isSnore })
    }

    @Test
    fun aRowEndsWhenTheMicrophoneStartsAgain() {
        val monitor = SnoreMonitor(DetectionConfig(listener = Listener.TRAINED_EAR), ear = { CompletableFuture.completedFuture(Hearing(90)) })
        var hasRestarted = false
        val night = Night(monitor).play(TestSounds(60.0).snoring(10.0, 25.0).snoring(27.0, 50.0).samples()) { second ->
            if (second >= 25.5 && !hasRestarted) monitor.restart().also { hasRestarted = true }
        }
        val before = night.sounds.filter { it.startMillis < 25_000 }
        assertTrue("${night.sounds.map { it.startMillis to it.inARow }}", before.size in 3..5 && before.all { it.inARow == before.size })
    }

    /** What the network hears afterwards in a recording is what it would have heard at once. */
    @Test
    fun theRoomIsFoundAgainInARecording() {
        for (gain in listOf(-10.0, 0.0, 15.0)) {
            val samples = TestSounds(120.0, room = 32.0).snoring(12.0, 60.0, level = 46.0).snoring(65.0, 110.0, level = 60.0).samples(gain)
            val night = Night(SnoreMonitor()).play(samples)
            val audio = AudioHistory(120).also { it.add(samples, samples.size, samples.size / 16L) }
            val spectrum = SpectrumAnalyzer()
            for (sound in night.sounds) {
                val found = EarWindows.roomLevel(audio, sound.startMillis / 100 * 100, sound.endMillis, sound.loudness, spectrum)
                assertEquals("$gain, ${sound.startMillis}, ${sound.loudness}", sound.loudestLevel - sound.loudness, found, 1f)
            }
            assertTrue(night.sounds.size > 15)
        }
    }

    @Test
    fun theNetworkHearsTheWholeSound() {
        val lengths = ArrayList<Int>()
        val ear = LateEar { _, windows -> Hearing(50).also { lengths += windows.size } }
        val night = Night(SnoreMonitor(ear = ear), ear).play(TestSounds(60.0).snore(12.0, 0.6).snore(20.0, 1.6).snore(30.0, 4.0).samples())
        assertEquals(night.sounds.map { EarWindows.starts(0, (it.seconds * 16_000).toLong()).size }, lengths)
        assertNotEquals(lengths.first(), lengths.last())
    }
}
