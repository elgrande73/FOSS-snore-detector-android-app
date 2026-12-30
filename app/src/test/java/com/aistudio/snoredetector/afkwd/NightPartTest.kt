package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.Recorded
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Who judged a night, and what was recorded of it. See "Who listens" in CONCEPT.md. */
class NightPartTest {
    private val start = 1_790_000_000_000L
    private val minute = 60_000L

    /** @param from in minutes from the start of the night on */
    private fun session(id: Long, from: Int, until: Int, listener: Listener? = Listener.TOGETHER, isHeard: Boolean = true, episodes: Int = 1, monitored: Double = (until - from).toDouble(), sounds: Int? = 90) = SnoreSession(
        List(episodes) { SnoreEvent(id = (id * 100 + it).toInt(), timestamp = start + from * minute + 5_000, durationSeconds = 10.0, maxDb = 40f, sessionId = id) },
        MonitoringSession(
            id, start + from * minute, start + until * minute, monitored, snoreEventCount = episodes,
            detectionSettings = listener?.let { DetectionConfig(listener = it).toSnapshot() } ?: "minVolumeDb=45", isHeardByNetwork = isHeard, soundCount = sounds
        )
    )

    /** @param parts from and until, in seconds from the start of the night on */
    private fun recording(isWhole: Boolean, vararg parts: Pair<Int, Int>) =
        SessionRecording(start + parts[0].first * 1000, parts.map { (from, until) -> SoundPart(File("x.aac"), start + from * 1000L, start + until * 1000L, isOfWholeNight = isWhole) }, isWhole)

    private fun night(vararg sessions: SnoreSession, recordings: List<SessionRecording> = emptyList()) = HistoryNight.of(sessions.toList(), recordings)
    private fun judges(vararg sessions: SnoreSession) = night(*sessions).parts.map { it.judge }

    @Test
    fun everySessionHasOneJudge() {
        for (listener in Listener.entries) {
            assertEquals(listOf(listener), judges(session(1, 0, 480, listener, isHeard = true)))
            assertEquals("Classic has to do it", listOf(Listener.CLASSIC), judges(session(1, 0, 480, listener, isHeard = false)))
            assertEquals(listener.usesNetwork, night(session(1, 0, 480, listener, isHeard = false)).parts.single().lacksNetwork)
        }
        assertEquals("Versions before 2.0 had other rules", listOf(null), judges(session(1, 0, 480, listener = null, isHeard = false)))
        assertEquals(listOf(Listener.CLASSIC, Listener.TOGETHER), judges(session(1, 0, 3, isHeard = false), session(2, 20, 480)))
    }

    /** A short test in a quiet room would otherwise name a judge who was not there. */
    @Test
    fun aSessionWithoutSoundsHasNothingToJudge() {
        // Nobody has missed anything in it, so it counts as heard
        val quiet = session(1, 0, 5, isHeard = true, episodes = 0, sounds = 0)
        val unheard = session(2, 20, 480, isHeard = false)
        assertEquals(listOf(Listener.CLASSIC), judges(quiet, unheard))
        val summary = NightStats.summarizeNight(listOf(quiet, unheard).map { it.recorded!! })
        assertEquals(setOf(Listener.CLASSIC) to true, summary.judges to summary.isLeftToClassic)
        assertEquals("A few sounds are enough", 2, judges(session(1, 0, 5, episodes = 0, sounds = 3), unheard).size)
        assertEquals("Nobody noted the sounds of this one", 2, judges(session(1, 0, 5, sounds = null), unheard).size)
        assertEquals("It only paused until the phone was switched off", 1, judges(session(1, 0, 5, episodes = 0, monitored = 0.0, sounds = null), unheard).size)

        val alone = night(quiet, recordings = listOf(recording(true, 0 to 300)))
        assertEquals(listOf(false), alone.parts.map { it.hasSounds })
        assertEquals("What was recorded is still true", Recorded.EVERYTHING, alone.recording)
        assertEquals(emptySet<Listener>(), alone.summary!!.judges)
    }

    @Test
    fun whatWasRecordedIsReadFromWhatIsThere() {
        fun recorded(vararg recordings: SessionRecording) = night(session(1, 0, 60), recordings = recordings.toList()).recording
        assertEquals("Nothing, or deleted since then", Recorded.NOTHING, recorded())
        assertEquals(Recorded.EPISODES, recorded(recording(false, 4 to 16, 300 to 420)))
        assertEquals("In parts of 20 minutes, and a moment later than the session", Recorded.EVERYTHING, recorded(recording(true, 3 to 1200, 1200 to 2400, 2400 to 3600)))
        assertEquals("Then the storage was full", Recorded.PARTLY, recorded(recording(true, 0 to 1200)))
        assertEquals("Switched while it was going on", Recorded.PARTLY, recorded(recording(true, 0 to 1200), recording(false, 1300 to 1400)))
        // Where the microphone was off, nothing could be recorded
        val paused = session(1, 0, 60, monitored = 40.0)
        assertEquals(Recorded.EVERYTHING, night(paused, recordings = listOf(recording(true, 0 to 1200, 2400 to 3600))).recording)
        assertEquals("It takes a moment until the recording begins", Recorded.EVERYTHING, night(session(1, 0, 1), recordings = listOf(recording(true, 4 to 60))).recording)
    }

    @Test
    fun aNightWithDifferentSessionsIsPartlyRecorded() {
        val night = night(session(1, 0, 10, isHeard = false), session(2, 30, 60), recordings = listOf(recording(false, 4 to 16), recording(true, 1800 to 3600)))
        assertEquals(listOf(Recorded.EPISODES, Recorded.EVERYTHING), night.parts.map { it.recording })
        assertEquals(Recorded.PARTLY, night.recording)
        assertEquals(listOf(1L to start, 2L to start + 30 * minute), night.parts.map { it.sessionId to it.startMillis })
    }

    /** The statistics only point out nights that Classic had to judge alone. */
    @Test
    fun theSummaryNamesEverybodyWhoJudged() {
        val both = NightStats.summarizeNight(listOf(session(1, 0, 3, isHeard = false), session(2, 20, 480)).map { it.recorded!! })
        assertEquals(setOf(Listener.CLASSIC, Listener.TOGETHER) to false, both.judges to both.isLeftToClassic)
        val alone = NightStats.summarizeNight(listOf(session(1, 0, 480, isHeard = false).recorded!!))
        assertEquals(setOf(Listener.CLASSIC) to true, alone.judges to alone.isLeftToClassic)
        val chosen = NightStats.summarizeNight(listOf(session(1, 0, 480, Listener.CLASSIC, isHeard = false).recorded!!))
        assertEquals(setOf(Listener.CLASSIC) to false, chosen.judges to chosen.isLeftToClassic)
        assertEquals(1, NightStats.judgedDifferently(listOf(both, alone, chosen)))
        assertEquals("Nobody else judged", 0, NightStats.judgedDifferently(listOf(alone, chosen)))

        val rows = AudioExportManager.generateNightCsv(listOf(both, alone)).trim().split("\n")
        val column = rows.first().split(",").indexOf("Judged_By")
        assertEquals(listOf("TOGETHER+CLASSIC", "CLASSIC"), rows.drop(1).map { it.split(",")[column] })
    }
}
