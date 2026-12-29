package com.aistudio.snoredetector.afkwd

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Ear
import com.aistudio.snoredetector.afkwd.dsp.SnoreEpisode
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import kotlinx.coroutines.runBlocking

/** A night of four minutes with everything that the app stores of it, also the sound. Only Classic has heard it. */
object RecordedNight {
    const val SECONDS = 240
    const val START = 1_790_000_000_000L

    /** Snoring that Classic doesn't find, because it is much too uneven, and some that it does. */
    val samples by lazy {
        val uneven = TestSounds(SECONDS.toDouble()).snoring(12.0, 60.0)
        for (i in 0 until 12) uneven.snore(80.0 + i * 5, seconds = if (i % 2 == 0) 0.6 else 1.9, level = 44.0 + i % 3)
        uneven.snoring(150.0, 200.0).speech(205.0, 225.0).samples()
    }

    class Listened(val sounds: List<Sound>, val episodes: List<SnoreEpisode>)

    fun listen(ear: Ear? = null): Listened {
        val monitor = SnoreMonitor(DetectionConfig(), recordsEpisodes = false, ear = ear)
        val buffer = ShortArray(1024)
        val sounds = ArrayList<Sound>()
        val episodes = ArrayList<SnoreEpisode>()
        for (from in 0..samples.size - 1024 step 1024) {
            monitor.process(samples.copyInto(buffer, 0, from, from + 1024), 1024, START + (from + 1024) / 16L)
            episodes += monitor.takeEpisodes().filter { it.isFinished }.map { it.episode }
            sounds += monitor.takeSounds()
        }
        episodes += monitor.takeEpisodes(all = true).map { it.episode }
        return Listened(sounds + monitor.takeSounds(), episodes)
    }

    private val listened by lazy { listen() }
    val sounds: List<Sound> get() = listened.sounds

    /** What "Whole episodes" records of it, in seconds. */
    val episodes: List<Pair<Int, Int>> get() = listened.episodes.map { episode -> ((episode.startMillis - START) / 1000).toInt().let { it - 1 to it + episode.seconds.toInt() + 2 } }

    /**
     * Stores it as if it had begun at [start].
     *
     * @param parts what was recorded of it, in seconds
     */
    fun save(start: Long = START, parts: List<Pair<Int, Int>> = listOf(0 to SECONDS), isWhole: Boolean = true): Long = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getDatabase(context)
        val later = start - START
        val id = db.sessionDao().insertSession(MonitoringSession(startTime = start, endTime = start + SECONDS * 1000, monitoredMinutes = SECONDS / 60.0, detectionSettings = DetectionConfig().toSnapshot(), backgroundDb = 30f))
        val points = sounds.map { TracePoint.of(it, DetectionConfig()) }.map { it.copy(startMillis = it.startMillis + later) }
        db.traceDao().save(SessionTrace(id, TraceCodec.encode(Trace(start, points, List(4) { 30f }))))
        for (episode in listened.episodes) db.snoreDao().insertEvent(SnoreEvent(timestamp = episode.startMillis + later, durationSeconds = episode.seconds, maxDb = 40f, sessionId = id))
        for ((from, until) in parts) {
            PcmFile(SessionRecordingStore.newRecording(SessionRecordingStore.directory(context), start, isWhole), "${start + from * 1000L}-${(until - from) * 1000L}")
                .write(samples.copyOfRange(from * 16_000, until * 16_000))
        }
        NightCounter(context).update()
        id
    }
}
