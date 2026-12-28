package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.AudioHistory
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnoreMonitorTest {
    private class Night(val monitor: SnoreMonitor) {
        val updates = ArrayList<EpisodeUpdate>()

        /** When each update came, in seconds. */
        val updateTimes = ArrayList<Double>()
        val episodes get() = updates.filter { it.isFinished }.map { it.episode }

        /** The recording of the first episode, as it would lie on the disk. */
        val audio get() = updates.filter { it.number == 1 }.mapNotNull { it.audio?.samples?.toList() }.flatten()
        val sounds = ArrayList<Sound>()
        val snoringSeconds = ArrayList<Double>()

        fun play(samples: ShortArray, from: Long = 0) = apply {
            val offset = from
            val buffer = ShortArray(1024)
            for (from in 0..samples.size - 1024 step 1024) {
                samples.copyInto(buffer, 0, from, from + 1024)
                val second = from / 16000.0
                monitor.process(buffer, 1024, offset + (from + 1024) / 16L)
                if (monitor.reading.isSnoring) snoringSeconds += second
                sounds += monitor.takeSounds()
                monitor.takeEpisodes().forEach { updates += it; updateTimes += second }
            }
        }

        fun finish() = apply {
            updates += monitor.takeEpisodes(all = true)
            sounds += monitor.takeSounds()
        }
    }

    private fun night(recordedSeconds: Int = SnoreMonitor.WHOLE_EPISODE) = Night(SnoreMonitor(DetectionConfig(), recordedSeconds))

    @Test
    fun snoresWithoutALongPauseAreOneEpisode() {
        // 24 seconds of silence, as long as an average breathing pause, belong to the episode. 40 seconds end it
        val night = night().play(TestSounds(320.0).snoring(10.0, 40.0).snoring(64.0, 94.0).snoring(134.0, 164.0).samples())
        // Both are over for long, so they are complete before the night is
        assertEquals(2, night.episodes.size)
        val (first, second) = night.episodes
        assertEquals(10_000.0, first.startMillis.toDouble(), 300.0)
        assertEquals(84.0, first.seconds, 3.0)
        assertTrue(first.snores.size >= 14)
        assertEquals(134_000.0, second.startMillis.toDouble(), 300.0)
        assertEquals(2, night.finish().episodes.size)
    }

    /** Whoever changes in the middle of an episode when it is over must not lose a snore or get one twice. */
    @Test
    fun theEndOfAnEpisodeCanChangeWhileMonitoring() {
        val samples = TestSounds(320.0).snoring(10.0, 60.0).snoring(80.0, 130.0).snoring(175.0, 225.0).samples()
        val changed = 1720 * 1024 // after 110 seconds, in the second part
        val expected = night().play(samples).finish().sounds.filter { it.isSnore }.map { it.startMillis }
        for ((before, after) in listOf(30 to 10, 10 to 60, 60 to 10, 20 to 60)) {
            val monitor = SnoreMonitor(DetectionConfig(maxBreak = before))
            val night = Night(monitor).play(samples.copyOfRange(0, changed))
            monitor.config = DetectionConfig(maxBreak = after)
            night.play(samples.copyOfRange(changed, samples.size), from = changed / 16L).finish()
            val absorbed = night.updates.flatMap { it.absorbed }
            val snores = night.updates.filter { it.number !in absorbed }.groupBy { it.number }.values.flatMap { it.last().episode.snores }.map { it.startMillis }
            assertEquals("$before to $after", expected, snores.sorted())
        }
    }

    @Test
    fun anEpisodeIsReportedAtOnceAndKeptUpToDate() {
        val night = night().play(TestSounds(200.0).snoring(10.0, 90.0).samples())
        // With the third snore, eight seconds after the first one
        assertEquals(20.0, night.updateTimes.first(), 1.0)
        assertEquals("The first ones count too", 3, night.updates.first().episode.snores.size)
        assertTrue(night.updates.first().isNew && !night.updates.first().isFinished)
        assertEquals("Only one is new", 1, night.updates.count { it.isNew })
        assertTrue("Every 15 s while it goes on: ${night.updateTimes}", night.updateTimes.zipWithNext { a, b -> b - a }.dropLast(1).all { it in 14.0..17.0 })
        assertEquals(night.updates.map { it.episode.snores.size }.sorted(), night.updates.map { it.episode.snores.size })
        assertTrue(night.updates.last().isFinished)
        val pieces = night.updates.map { (it.audio?.samples?.size ?: 0) / 16_000 }
        assertTrue("Its recording grows piece by piece: $pieces", pieces.max() < 25 && pieces.count { it > 0 } >= 5)
    }

    @Test
    fun anEpisodeAtTheEndIsNotLost() {
        val night = night().play(TestSounds(45.0).snoring(8.0, 44.0).samples())
        assertEquals("Still going on", 0, night.episodes.size)
        assertEquals(1, night.finish().episodes.size)
    }

    @Test
    fun theDashboardFollowsAnEpisodeUntilItsPause() {
        val night = night().play(TestSounds(90.0).snoring(10.0, 50.0).samples())
        assertTrue("From ${night.snoringSeconds.first()}", night.snoringSeconds.first() in 15.0..35.0)
        assertTrue("Until ${night.snoringSeconds.last()}", night.snoringSeconds.last() in 55.0..63.0)
    }

    @Test
    fun noAudioIsKeptIfClipsAreOff() {
        val night = night(recordedSeconds = 0).play(TestSounds(45.0).snoring(8.0, 44.0).samples()).finish()
        assertEquals(1, night.episodes.size)
        assertTrue(night.updates.all { it.audio == null })
    }

    @Test
    fun recordingCanBeSwitchedWhileMonitoring() {
        val night = night()
        val snoring = TestSounds(45.0).snoring(8.0, 44.0).samples()
        night.monitor.recordedSeconds = 0
        night.play(snoring).finish()
        assertTrue(night.updates.isNotEmpty() && night.updates.all { it.audio == null })
        val later = night(recordedSeconds = 0)
        later.monitor.recordedSeconds = SnoreMonitor.WHOLE_EPISODE
        assertTrue(later.play(snoring).finish().audio.isNotEmpty())
    }

    @Test
    fun theHistoryReturnsTheRightPieceAlsoAfterItWrapped() {
        val history = AudioHistory(seconds = 2)
        val block = ShortArray(1600)
        for (n in 0 until 35) { // 3.5 s: 0.1 s each, filled with its number
            block.fill(n.toShort())
            history.add(block, 1600, (n + 1) * 100L)
        }
        fun cut(from: Long, to: Long) = history.cut(history.position(from), history.position(to))
        assertArrayEquals(ShortArray(3200) { if (it < 1600) 20 else 21 }, cut(2_000, 2_200).samples)
        assertEquals("Goes on where the last piece ended", 35_200L, cut(2_000, 2_200).end)
        val all = cut(0, 3_500)
        assertEquals("Older sound is gone", 32_000, all.samples.size)
        assertEquals(1_500L, all.startMillis)
        assertEquals("The future is empty", 1600, cut(3_400, 9_000).samples.size)
        assertEquals("Nothing twice", 0, cut(3_500, 3_400).samples.size)
    }
}
