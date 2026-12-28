package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.AudioHistory
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.NearMissSound
import com.aistudio.snoredetector.afkwd.dsp.SnoreEpisode
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SnoreMonitorTest {
    private class Night(val monitor: SnoreMonitor) {
        val episodes = ArrayList<SnoreEpisode>()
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
                episodes += monitor.takeEpisodes()
                nearMisses += monitor.takeNearMisses()
            }
        }

        fun finish() = apply {
            episodes += monitor.takeEpisodes(all = true)
            sounds += monitor.takeSettled()
            nearMisses += monitor.takeNearMisses(all = true)
        }
    }

    private fun night(collectsNearMisses: Boolean = false, keepsAudio: Boolean = true) =
        Night(SnoreMonitor(DetectionConfig(), keepsAudio) { collectsNearMisses })

    @Test
    fun snoresWithoutALongPauseAreOneEpisode() {
        val night = night().play(TestSounds(150.0).snoring(10.0, 40.0).snoring(80.0, 100.0).samples())
        // Both have ended long ago, so they are stored before the night is over
        assertEquals(2, night.episodes.size)
        val (first, second) = night.episodes
        assertEquals(10_000.0, first.startMillis.toDouble(), 300.0)
        assertEquals(30.0, first.seconds, 3.0)
        assertTrue(first.snores.size >= 7)
        assertEquals(80_000.0, second.startMillis.toDouble(), 300.0)
        assertTrue(night.finish().episodes.size == 2)
    }

    @Test
    fun anEpisodeAtTheEndIsNotLost() {
        val night = night().play(TestSounds(45.0).snoring(8.0, 44.0).samples())
        assertEquals(0, night.episodes.size)
        assertEquals(1, night.finish().episodes.size)
    }

    @Test
    fun theDashboardFollowsAnEpisodeUntilItsPause() {
        val night = night().play(TestSounds(90.0).snoring(10.0, 50.0).samples())
        assertTrue("From ${night.snoringSeconds.first()}", night.snoringSeconds.first() in 15.0..35.0)
        assertTrue("Until ${night.snoringSeconds.last()}", night.snoringSeconds.last() in 55.0..63.0)
    }

    @Test
    fun theClipHoldsTheEpisodeOrItsLoudestMoment() {
        val short = night().play(TestSounds(70.0).snoring(10.0, 26.0, period = 2.5).samples()).finish().episodes.single()
        assertEquals(12.0, short.audio.size / 16000.0, 0.1)

        // Four minutes of snoring with one loud snore in the third
        val long = night().play(TestSounds(300.0).snoring(10.0, 250.0).snore(160.5, level = 58.0).samples()).finish()
        val episode = long.episodes.single()
        assertEquals(12.0, episode.audio.size / 16000.0, 0.01)
        assertEquals(160.5, episode.loudest.startMillis / 1000.0, 1.0)
        val peak = episode.audio.indices.maxBy { abs(episode.audio[it].toInt()) } / 16000.0
        assertTrue("Loudest at $peak s of the clip", peak in 2.0..6.0)
    }

    @Test
    fun noAudioIsKeptIfClipsAreOff() {
        val episode = night(keepsAudio = false).play(TestSounds(45.0).snoring(8.0, 44.0).samples()).finish().episodes.single()
        assertEquals(0, episode.audio.size)
    }

    @Test
    fun nothingCountsWhileMediaPlays() {
        val samples = TestSounds(120.0).snoring(10.0, 118.0).samples()
        val night = night().play(samples) { it in 40.0..80.0 }.finish()
        assertTrue(night.sounds.none { it.startMillis in 41_000..79_000 })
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
