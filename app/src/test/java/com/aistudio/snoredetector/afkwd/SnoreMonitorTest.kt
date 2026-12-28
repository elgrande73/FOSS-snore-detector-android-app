package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.AudioHistory
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.NearMissSound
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

        /** The last recording that was handed over, as it would lie on the disk. */
        val audio get() = updates.mapNotNull { it.audio }.last()
        val nearMisses = ArrayList<NearMissSound>()
        val sounds = ArrayList<Sound>()
        val snoringSeconds = ArrayList<Double>()

        fun play(samples: ShortArray, isPaused: (Double) -> Boolean = { false }) = apply {
            val buffer = ShortArray(1024)
            for (from in 0..samples.size - 1024 step 1024) {
                samples.copyInto(buffer, 0, from, from + 1024)
                val second = from / 16000.0
                monitor.process(buffer, 1024, (from + 1024) / 16L, isPaused(second))
                if (monitor.reading.isSnoring) snoringSeconds += second
                sounds += monitor.takeSettled()
                monitor.takeEpisodes().forEach { updates += it; updateTimes += second }
                nearMisses += monitor.takeNearMisses()
            }
        }

        fun finish() = apply {
            updates += monitor.takeEpisodes(all = true)
            sounds += monitor.takeSettled()
            nearMisses += monitor.takeNearMisses(all = true)
        }
    }

    private fun night(collectsNearMisses: Boolean = false, keepsAudio: Boolean = true) =
        Night(SnoreMonitor(DetectionConfig(), keepsAudio) { collectsNearMisses })

    @Test
    fun snoresWithoutALongPauseAreOneEpisode() {
        // 30 seconds of silence belong to the episode, 70 seconds end it
        val night = night().play(TestSounds(320.0).snoring(10.0, 40.0).snoring(70.0, 100.0).snoring(170.0, 200.0).samples())
        // Both are over for long, so they are complete before the night is
        assertEquals(2, night.episodes.size)
        val (first, second) = night.episodes
        assertEquals(10_000.0, first.startMillis.toDouble(), 300.0)
        assertEquals(90.0, first.seconds, 3.0)
        assertEquals("The pause doesn't count as snoring", 60.0, first.snoringSeconds, 6.0)
        assertTrue(first.snores.size >= 14)
        assertEquals(170_000.0, second.startMillis.toDouble(), 300.0)
        assertEquals(2, night.finish().episodes.size)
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
        assertTrue("A recording is only handed over when it has changed", night.updates.count { it.audio != null } < night.updates.size)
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
    fun theClipHoldsTheLoudestSnore() {
        // Four minutes of snoring with one loud snore in the third
        val night = night().play(TestSounds(300.0).snoring(10.0, 250.0).snore(160.5, level = 58.0).samples()).finish()
        assertEquals(12.0, night.audio.size / 16000.0, 0.01)
        assertEquals(160.5, night.episodes.single().loudest.startMillis / 1000.0, 1.0)
        val peak = night.audio.indices.maxBy { abs(night.audio[it].toInt()) } / 16000.0
        assertTrue("Loudest at $peak s of the clip", peak in 2.0..6.0)
    }

    @Test
    fun theClipOfAShortEpisodeHasNoSilenceAtItsEnd() {
        val night = Night(SnoreMonitor(DetectionConfig(minSeries = 2))).play(TestSounds(130.0).snore(20.0).snore(24.0).samples())
        val episode = night.episodes.single()
        assertEquals(2, episode.snores.size)
        // From 0.7 s before the first snore, or 3 s before the loudest one, to 0.7 s after the last one
        assertTrue("${night.audio.size / 16000.0} s", night.audio.size / 16000.0 in 4.0..7.5)
    }

    @Test
    fun noAudioIsKeptIfClipsAreOff() {
        val night = night(keepsAudio = false).play(TestSounds(45.0).snoring(8.0, 44.0).samples()).finish()
        assertEquals(1, night.episodes.size)
        assertTrue(night.updates.all { it.audio == null })
    }

    @Test
    fun nothingCountsWhileMediaPlays() {
        val samples = TestSounds(160.0).snoring(10.0, 158.0).samples()
        val night = night().play(samples) { it in 40.0..115.0 }.finish()
        assertTrue(night.sounds.none { it.startMillis in 41_000..114_000 })
        assertEquals(2, night.episodes.size)
    }

    @Test
    fun aConversationIsAtMostAFewNearMisses() {
        val samples = TestSounds(100.0).speech(10.0, 60.0).snore(75.0).samples()
        assertTrue(night().play(samples).finish().nearMisses.isEmpty())
        val misses = night(collectsNearMisses = true).play(samples).finish().nearMisses
        assertTrue("${misses.size}", misses.size in 1..4)
        val single = misses.single { it.sound.startMillis > 70_000 }
        assertEquals(single.sound.seconds + 1.4f, single.audio.size / 16000f, 0.1f)
    }

    @Test
    fun theHistoryReturnsTheRightPieceAlsoAfterItWrapped() {
        val history = AudioHistory(seconds = 2)
        val block = ShortArray(1600)
        for (n in 0 until 35) { // 3.5 s: 0.1 s each, filled with its number
            block.fill(n.toShort())
            history.add(block, 1600, (n + 1) * 100L)
        }
        assertArrayEquals(ShortArray(3200) { if (it < 1600) 20 else 21 }, history.cut(2_000, 2_200))
        assertEquals("Older sound is gone", 32_000, history.cut(0, 3_500).size)
        assertEquals("The future is empty", 1600, history.cut(3_400, 9_000).size)
        assertTrue(history.reachesBackTo(1_500) && !history.reachesBackTo(1_400))
    }
}
