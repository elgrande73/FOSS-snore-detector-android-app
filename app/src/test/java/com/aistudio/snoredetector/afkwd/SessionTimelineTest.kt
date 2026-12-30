package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.LiveTraceRecorder
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.allSessions
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LiveReading
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.dsp.missing
import com.aistudio.snoredetector.afkwd.ui.length
import com.aistudio.snoredetector.afkwd.ui.moved
import com.aistudio.snoredetector.afkwd.ui.ticks
import com.aistudio.snoredetector.afkwd.ui.zoomed
import java.util.TimeZone
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The logic behind the session timeline and the live chart. */
class SessionTimelineTest {
    private val hour = 3_600_000L
    private val night = 0L..8 * hour

    @Test
    fun zoomingKeepsTheChosenTimeInPlace() {
        val zoomed = night.zoomed(2f, at = 2 * hour, limits = night)
        assertEquals(hour..5 * hour, zoomed) // a quarter from the left before and after
        assertEquals(night, zoomed.zoomed(0.5f, at = 2 * hour, limits = night))
    }

    @Test
    fun theWindowStaysInsideTheSessionAndDoesNotGetTooSmall() {
        assertEquals(night, night.zoomed(0.1f, 0, night))
        assertEquals(0L..4 * hour, (2 * hour..6 * hour).moved(-5 * hour, night))
        assertEquals(4 * hour..8 * hour, (2 * hour..6 * hour).moved(5 * hour, night))
        assertEquals(20_000L, night.zoomed(100_000f, hour, night).length)
        // A session shorter than the smallest window is shown as a whole
        assertEquals(0L..5_000L, (0L..5_000L).zoomed(2f, 0, 0L..5_000L))
    }

    @Test
    fun ticksAreRoundLocalTimesAndFit() {
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals(listOf(0L, 2 * hour, 4 * hour, 6 * hour, 8 * hour), night.ticks(6, utc))
        val india = TimeZone.getTimeZone("Asia/Kolkata") // half an hour off
        assertTrue(night.ticks(6, india).all { (it + 5 * hour + hour / 2) % (2 * hour) == 0L })
        assertTrue((10L * hour..10L * hour + 20_000).ticks(5, utc).size in 2..5)
    }

    private fun snore(time: Long, loudness: Float = 15f, likeness: Float = 80f, series: Int = 6, isSnore: Boolean = true) =
        TracePoint(time, 1f, loudness, likeness, series, if (isSnore) null else Rejection.UNSTEADY)

    @Test
    fun otherSettingsCanBeTriedOnARecordedSession() {
        val sounds = listOf(
            snore(0), snore(4_000), snore(8_000),
            snore(12_000, likeness = 50f, isSnore = false),
            snore(38_999), // less than half a minute after the end of the third
            snore(70_000), // half a minute after the end of the last one: a new episode
            snore(82_000, series = 2, isSnore = false)
        )
        val events = listOf(SnoreEvent(1, 0, 39.999, 50f, sessionId = 1), SnoreEvent(2, 70_000, 1.0, 50f, sessionId = 1))
        val night = NightTrace.of(listOf(SnoreSession(events, session(1, 0))), mapOf(1L to Trace(0, sounds, emptyList())))
        fun NightTrace.describe() = episodes.map { it.range to it.snores.size } to snoreCount
        assertEquals(listOf(0L..39_999L to 4, 70_000L..71_000L to 1) to 5, night.describe())
        assertEquals("The settings that were in use", night.describe(), night.with(DetectionConfig()).describe())
        assertEquals(listOf(0L..39_999L to 5, 70_000L..83_000L to 2) to 7, night.with(DetectionConfig(minLikeness = 45f, minSeries = 2)).describe())
        assertEquals(emptyList<Any>() to 0, night.with(DetectionConfig(minLoudness = 20f)).describe())
        // In the first one, no snore came for 26 seconds. With another limit, that ends it or joins all of them
        assertEquals(listOf(listOf(9_000L..38_999L), emptyList()), night.episodes.map { it.breaks })
        assertEquals(listOf(0L..9_000L to 3, 38_999L..39_999L to 1, 70_000L..71_000L to 1) to 5, night.with(DetectionConfig(maxBreak = 20)).describe())
        assertEquals(listOf(0L..71_000L to 5) to 5, night.with(DetectionConfig(maxBreak = 60)).describe())
        val called = NightTrace.of(listOf(SnoreSession(events, session(1, 0).copy(gaps = SessionGap.encode(listOf(SessionGap(80_000, 200_000, Gap.CALL)))))), mapOf(1L to Trace(0, sounds, emptyList())))
        assertEquals("A call came nine seconds after the second one", listOf(false, true), called.episodes.map { called.isCut(it, 30) })
        assertEquals(listOf(false, false), night.episodes.map { night.isCut(it, 30) })
        // Whoever deletes an episode says that it was no snoring
        val deleted = NightTrace.of(listOf(SnoreSession(events.take(1), session(1, 0))), mapOf(1L to Trace(0, sounds, emptyList())))
        assertEquals(listOf(0L..39_999L to 4) to 4, deleted.describe())
        assertEquals(Rejection.DELETED, deleted.points[5].rejection)
        assertEquals("With other settings neither", deleted.describe(), deleted.with(DetectionConfig(minSeries = 3)).describe())
    }

    /** Whatever the settings are, nothing counts in the time of an episode that was deleted. */
    @Test
    fun aDeletedEpisodeStaysDeletedWithOtherSettings() {
        val sounds = listOf(snore(0), snore(4_000), snore(8_000)) + (0..5).map { snore(60_000L + it * 4_000, loudness = if (it % 2 == 0) 15f else 6f, isSnore = it % 2 == 0) }
        val events = listOf(SnoreEvent(1, 0, 9.0, 50f, sessionId = 1))
        val night = NightTrace.of(listOf(SnoreSession(events, session(1, 0))), mapOf(1L to Trace(0, sounds, emptyList())))
        assertEquals("Also what was too quiet in between", listOf(Rejection.DELETED, Rejection.DELETED, Rejection.DELETED), night.points.slice(3..5).map { it.rejection })
        val sensitive = night.with(DetectionConfig(minLoudness = 6f, minLikeness = 20f, minSeries = 1))
        assertEquals(listOf(0L..9_000L, 80_000L..81_000L), sensitive.episodes.map { it.range })
        // That is stored, so it stays that way when the settings change again
        val again = TraceCodec.decode(TraceCodec.encode(Trace(0, sensitive.points, emptyList())))!!
        assertEquals(sensitive.points, again.points)
    }

    /** What a sound was like is stored for good. Otherwise nobody would know why it doesn't count any more. */
    @Test
    fun theReasonSurvivesOtherSettings() {
        val voice = TracePoint(0, 1f, 15f, 45f, 6, Rejection.VOICE)
        assertEquals(Rejection.VOICE, voice.flaw)
        val events = emptyList<SnoreEvent>()
        val night = NightTrace.of(listOf(SnoreSession(events, session(1, 0))), mapOf(1L to Trace(0, listOf(voice), emptyList())))
        val counted = night.with(DetectionConfig(minLikeness = 40f)).points.single()
        assertNull("It counts", counted.rejection)
        val stored = TraceCodec.decode(TraceCodec.encode(Trace(0, listOf(counted), emptyList())))!!.points.single()
        assertEquals(counted, stored)
        fun NightTrace.reason() = points.single().rejection
        val later = NightTrace.of(listOf(SnoreSession(listOf(SnoreEvent(1, 0, 1.0, 50f, sessionId = 1)), session(1, 0))), mapOf(1L to Trace(0, listOf(stored), emptyList())))
        assertEquals(listOf(Rejection.VOICE, Rejection.TOO_QUIET, Rejection.NOT_REPEATED), listOf(DetectionConfig(), DetectionConfig(minLoudness = 20f), DetectionConfig(minLikeness = 40f, minSeries = 7)).map { later.with(it).reason() })
        // Up to beta 22, only what a sound was rejected for was stored
        assertEquals(Rejection.UNLIKE_SNORE, later.with(DetectionConfig(minLikeness = 90f)).run { TracePoint(0, 1f, 15f, 45f, 6, null).missing(DetectionConfig()) })
    }

    @Test
    fun tracesOfEarlierBetasCanStillBeRead() {
        val sounds = listOf(TracePoint(100, 1f, 15f, 45f, 6, Rejection.VOICE), TracePoint(4_100, 1f, 15f, 80f, 6, null), TracePoint(8_100, 1f, 15f, 80f, 2, Rejection.NOT_REPEATED))
        val data = AppTestData.traceBeforeTheNetwork(Trace(0, sounds, listOf(30f)), version = 2)
        // The last byte of a sound had only one of the two reasons
        for (index in sounds.indices) (17 + index * 8 + 7).let { data[it] = (data[it] % 16).toByte() }
        assertEquals(sounds, TraceCodec.decode(data)!!.points)
        // Up to beta 20, a trace began at any millisecond
        java.nio.ByteBuffer.wrap(data).putLong(1, 79)
        val old = TraceCodec.decode(data)!!
        assertEquals("Its sounds are whole tenths now, and stay where they are when they are stored again", sounds, old.points)
        assertEquals(sounds, TraceCodec.decode(TraceCodec.encode(old))!!.points)
        data[0] = 1
        assertEquals("Betas 5 to 8 did not count the sound itself", listOf(7, 7, 3), TraceCodec.decode(data)!!.points.map { it.series })
        data[0] = 5
        assertNull("A newer version", TraceCodec.decode(data))
    }

    @Test
    fun everySnoreBelongsToItsEpisodeAlsoTheFirstOne() {
        // As the service hears them. Stored, the sounds begin at a tenth of a second
        val heard = listOf(snore(52_690), snore(56_480), snore(60_275))
        val trace = TraceCodec.decode(TraceCodec.encode(Trace(0, heard, emptyList())))!!
        assertEquals(52_600L, trace.points.first().startMillis)
        val night = NightTrace.of(listOf(SnoreSession(listOf(SnoreEvent(1, 52_690, 8.585, 50f, sessionId = 1)), session(1, 0))), mapOf(1L to trace))
        val episode = night.episodes.single()
        assertEquals(3, episode.snores.size)
        assertEquals(listOf(episode, episode, episode), trace.points.map { night.episodeAt(it.startMillis) })
        assertEquals(listOf(null, null), listOf(52_000L, 62_000L).map(night::episodeAt))
    }

    /** Otherwise trying the settings of a night again would find other snores than were counted. */
    @Test
    fun aStoredNightHasTheSameEpisodesAsWhileItWasHeard() {
        val random = Random(5)
        for (night in 1..200) {
            // Mostly about ten seconds from one to the next, where a tenth can decide
            var time = 1_790_000_000_000L + random.nextLong(1_000)
            val start = time - random.nextLong(5_000)
            val heard = List(120) {
                time += if (random.nextInt(4) == 0) 9_900 + random.nextLong(300) else if (random.nextInt(12) == 0) 31_000 + random.nextLong(2_000) else 3_000 + random.nextLong(3_000)
                TracePoint(time, 0.3f + 2.7f * random.nextFloat(), 5f + 10 * random.nextFloat(), 45f + 40 * random.nextFloat(), 1 + random.nextInt(5), null)
            }
            val stored = TraceCodec.decode(TraceCodec.encode(Trace(start, heard, emptyList())))!!.points
            for (limit in listOf(10, 20, 30, 60)) {
                fun List<TracePoint>.found() = findEpisodes(DetectionConfig(maxBreak = limit)).map { episode -> episode.map(::indexOf) }
                assertEquals("Night $night, $limit s", heard.found(), stored.found())
            }
            assertEquals("Storing it again changes nothing", stored, TraceCodec.decode(TraceCodec.encode(Trace(start / 100 * 100, stored, emptyList())))!!.points)
        }
    }

    @Test
    fun storingNeverLiftsASoundOverAThreshold() {
        val close = TracePoint(0, 1.09f, 6.99f, 59.9f, 3, Rejection.UNSTEADY)
        val stored = TraceCodec.decode(TraceCodec.encode(Trace(0, listOf(close), emptyList())))!!.points.single()
        assertEquals(TracePoint(0, 1f, 6.75f, 59f, 3, Rejection.UNSTEADY), stored)
    }

    @Test
    fun theSettingsOfASessionCanBeReadBack() {
        val config = DetectionConfig(9f, 45f, 2, 60)
        assertEquals(config, parseDetectionSnapshot(config.toSnapshot()))
        assertEquals("Betas 5 to 8 did not count the sound itself", 5, parseDetectionSnapshot("minLoudness=7.0;minLikeness=60.0;minRepeats=4;ignoreMedia=true")!!.minSeries)
        assertNull(parseDetectionSnapshot(null))
        assertNull(parseDetectionSnapshot("useRms=true;rmsDbThreshold=55.0"))
    }

    private fun session(id: Long, start: Long, minutes: Double = 480.0) =
        MonitoringSession(id = id, startTime = start, endTime = start + 8 * hour, monitoredMinutes = minutes, detectionSettings = DetectionConfig().toSnapshot())

    @Test
    fun nightsWithoutSnoringAreListedToo() {
        val events = listOf(SnoreEvent(7, 50 * hour, 3.0, 50f, sessionId = 2), SnoreEvent(6, 2 * hour, 3.0, 50f, sessionId = 1))
        val sessions = allSessions(events, listOf(session(3, 72 * hour), session(2, 48 * hour), session(4, 24 * hour), session(1, 0)))
        assertEquals(listOf(3L, 2L, 4L, 1L), sessions.map { it.recorded?.id })
        assertEquals(sessions.size, sessions.map { it.key }.toSet().size)
        assertEquals(24 * hour to 32 * hour, sessions[2].startMillis to sessions[2].endMillis)
    }

    @Test
    fun theLiveChartKeepsTwoMinutesAndFollowsChangesOfItsSounds() {
        val recorder = LiveTraceRecorder()
        fun sound(start: Long) = Sound(start, 1f, 15f, -50f, -45f, SoundMeasures(1f, 1f, 0.3f, 0.8f), FloatArray(19) { 1f })
        var last: Sound? = null
        for (time in 0L until 300_000L step 64) {
            if (time % 4_000 < 64) last = sound(time - 1_000)
            recorder.add(LiveReading(time, if (time % 256 == 0L) 50f else 30f, 28f, 0f, last, isSnoring = false), time)
        }
        val trace = recorder.snapshot(DetectionConfig())
        assertTrue(trace.levels.size in 460..485)
        assertTrue(trace.levels.first().timeMillis >= 299_000 - 120_000)
        assertTrue("every step keeps its loudest moment", trace.levels.drop(1).all { it.db == 50f })
        assertEquals(30, trace.sounds.size)
        assertEquals(Rejection.NOT_REPEATED, trace.sounds.last().rejection)
    }
}
