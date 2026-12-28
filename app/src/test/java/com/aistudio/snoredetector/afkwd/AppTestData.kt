package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.LevelPoint
import com.aistudio.snoredetector.afkwd.data.LiveTrace
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NearMiss
import com.aistudio.snoredetector.afkwd.data.NearMissLabel
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LiveReading
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.io.File
import kotlin.random.Random

/** Fills the real app's storage for tests that open [MainActivity]. */
object AppTestData {
    const val NIGHTS = 3
    const val EVENTS_PER_NIGHT = 8

    /**
     * The database outlives a test in the same process, but its file does not. The factory of the
     * view models keeps the first application for good, and with it the settings of an earlier test.
     */
    fun resetDatabase() {
        ReflectionHelpers.setStaticField(ViewModelProvider.AndroidViewModelFactory::class.java, "_instance", null)
        ReflectionHelpers.getStaticField<AppDatabase?>(AppDatabase::class.java, "INSTANCE")?.close()
        ReflectionHelpers.setStaticField(AppDatabase::class.java, "INSTANCE", null)
    }

    fun grantPermissions() = shadowOf(ApplicationProvider.getApplicationContext<Application>())
        .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)

    /** Three nights of events, newest last; every third event has no recording. */
    fun seed(now: Long = 1_790_000_000_000L): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getDatabase(context)
        val clips = File(context.filesDir, "snore_clips").apply { mkdirs() }
        val hour = 3_600_000L
        for (night in 0 until NIGHTS) {
            val start = now - (NIGHTS - night) * 24 * hour
            val session = db.sessionDao().insertSession(
                MonitoringSession(
                    startTime = start, endTime = start + 8 * hour, monitoredMinutes = 480.0,
                    snoreEventCount = EVENTS_PER_NIGHT, totalSnoreMinutes = 12.0 + 20 * night,
                    longestEpisodeSeconds = 42.5, avgPeakDb = 47f, maxPeakDb = 61f, backgroundDb = 31f, detectionSettings = DetectionConfig().toSnapshot(),
                    appVersion = "2.0.0", tags = if (night == 1) "Alcohol\nSide sleeping" else null, aboveRoomDb = 17f,
                    mediaGapMinutes = if (night == NIGHTS - 1) 95.0 else 0.0, microphoneGapMinutes = 0.0
                )
            )
            db.traceDao().save(SessionTrace(session, TraceCodec.encode(night(start, night))))
            for (i in 0 until EVENTS_PER_NIGHT) {
                val at = start + (i + 1) * hour / 2
                val clip = if (i % 3 == 2) null else File(clips, "snore_$at.wav").also {
                    WavWriter.saveWavFile(it, 16000, listOf(ShortArray(1600) { n -> (n % 200).toShort() }))
                }
                db.snoreDao().insertEvent(
                    SnoreEvent(
                        timestamp = at, durationSeconds = 124.4 - 40 * (i % 4), maxDb = 43f + 4 * (i * 3 % 5), peakDb = 49f + 4 * (i * 3 % 5),
                        aboveRoomDb = 11f + 4 * (i * 3 % 5), likeness = 72f + 3 * i, snoreCount = 30 - 9 * (i % 4),
                        audioFilePath = clip?.absolutePath, sessionId = session
                    )
                )
            }
        }
        repeat(4) {
            db.nearMissDao().insert(
                NearMiss(
                    timestamp = now - it * hour, durationSeconds = 1.6, meanDb = 44f, audioFilePath = File(clips, "none.wav").path,
                    label = if (it < 3) NearMissLabel.SNORE.name else NearMissLabel.NOT_SNORE.name,
                    aboveRoomDb = 13f, likeness = if (it < 3) 52f else 41f, repeats = if (it < 3) 6 else 1,
                    reason = (if (it < 3) Rejection.UNSTEADY else Rejection.VOICE).name
                )
            )
        }
        db.errorLogDao().insertLog(
            ErrorLog(
                errorType = "MONITORING_INTERRUPTED", message = "Monitoring interrupted 02:14–07:00, then resumed.",
                diagnosticDetails = "BatteryOptimizationDisabled: false\nManufacturer: motorola", component = "SnoreDetectionService"
            )
        )
        context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear()
            .putBoolean("saveNearMisses", true).putBoolean("dynamicColor", false).commit()
    }

    /**
     * Lets the dashboard show a session in progress, without a microphone.
     * @param isCounted whether the last sound counts as a snore, or needs more like it.
     */
    fun pretendMonitoring(isRunning: Boolean, now: Long = System.currentTimeMillis(), isCounted: Boolean = false) {
        fun <T> set(name: String, value: T) = ReflectionHelpers.getStaticField<MutableStateFlow<T>>(SnoreDetectionService::class.java, name).run { this.value = value }
        val sounds = (0 until 28).map { i ->
            val start = now - 118_000 + i * 4_200L
            val isSnore = i % 9 != 4
            val sound = Sound(
                start, 1.2f, if (isSnore) 18f + i % 5 else 9f, -58f, -52f,
                SoundMeasures(if (isSnore) 1.8f else 7f, 9f, 0.4f, 0.8f), FloatArray(19) { 1f }
            )
            TracePoint.of(sound, DetectionConfig()).copy(series = (i % 9 + 1).coerceAtMost(8), rejection = if (isSnore && i % 9 != 4) null else Rejection.UNSTEADY) to sound
        }
        set("_liveTrace", if (!isRunning) LiveTrace() else LiveTrace(
            levels = (0 until 480).map { i ->
                val time = now - 120_000 + i * 250L
                val sound = sounds.firstOrNull { (point, _) -> time in point.timeMillis..point.endMillis }?.first
                LevelPoint(time, 31f + (i * 7 % 5) + (sound?.loudness ?: 0f), 31f)
            },
            sounds = sounds.map { it.first }
        ))
        set("_liveReading", if (isRunning) LiveReading(now, 52f, 31f, 21f, null, sounds.last().second.also { if (isCounted) it.series = 8 }, isSnoring = true) else null)
        set("_isCurrentlySnoring", isRunning)
        set("_sessionStartTime", if (isRunning) now - 3_725_000 else 0L)
        set("_sessionEventCount", if (isRunning) 7 else 0)
        set("_sessionSnoreCount", if (isRunning) 143 else 0)
        set("_isServiceRunning", isRunning)
    }

    /** Eight hours with snoring around the events, and other sounds in between. */
    private fun night(start: Long, seed: Int): Trace {
        val random = Random(seed)
        val points = ArrayList<TracePoint>()
        var time = start + 20_000
        while (time < start + 8 * 3_600_000L) {
            val minute = (time - start) / 60_000
            // Half a minute to two minutes of snoring every half hour, as in the events
            if (minute >= 30 && minute % 30 < 2 && minute < 30 * (EVENTS_PER_NIGHT + 1)) {
                points += TracePoint(time, 1f + random.nextFloat(), 12f + 14 * random.nextFloat(), 64f + 33 * random.nextFloat(), 5 + random.nextInt(9), null)
                time += 3_600 + random.nextLong(900)
            } else {
                val likeness = 75 * random.nextFloat()
                points += TracePoint(
                    time, 0.3f + 2 * random.nextFloat(), 6f + 18 * random.nextFloat() * random.nextFloat(), likeness, random.nextInt(if (likeness < 60) 7 else 4),
                    if (likeness < 60) Rejection.UNSTEADY else Rejection.NOT_REPEATED
                )
                time += 2_000 + random.nextLong(24_000)
            }
        }
        return Trace(start, points, List(480) { if (seed == NIGHTS - 1 && it in 300 until 395) Trace.gapValue(Gap.MEDIA) else 30f + it % 3 })
    }
}
