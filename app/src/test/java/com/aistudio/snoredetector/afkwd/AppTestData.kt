package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NearMiss
import com.aistudio.snoredetector.afkwd.data.NearMissLabel
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** Fills the real app's storage for tests that open [MainActivity]. */
object AppTestData {
    const val NIGHTS = 3
    const val EVENTS_PER_NIGHT = 8

    /** The database outlives a test in the same process, but its file does not. */
    fun resetDatabase() {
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
                    longestEpisodeSeconds = 42.5, avgPeakDb = 66f, maxPeakDb = 78f, backgroundDb = 38f,
                    appVersion = "2.0.0", tags = if (night == 1) "Alcohol\nSide sleeping" else null
                )
            )
            for (i in 0 until EVENTS_PER_NIGHT) {
                val at = start + (i + 1) * hour / 2
                val clip = if (i % 3 == 2) null else File(clips, "snore_$at.wav").also {
                    WavWriter.saveWavFile(it, 16000, listOf(ShortArray(1600) { n -> (n % 200).toShort() }))
                }
                db.snoreDao().insertEvent(
                    SnoreEvent(
                        timestamp = at, durationSeconds = 12.4 - 3 * (i % 4), maxDb = 57f + 5 * (i * 3 % 5), maxRms = 0.0012f * (1 + i * 3 % 5), meanZcr = 0.081f,
                        meanBandEnergy = 0.0312f, meanLowFreqRatio = 0.78f,
                        audioFilePath = clip?.absolutePath, sessionId = session
                    )
                )
            }
        }
        repeat(4) {
            db.nearMissDao().insert(
                NearMiss(
                    timestamp = now - it * hour, durationSeconds = 3.2, meanDb = 63f, meanZcr = 0.19f,
                    meanBandEnergy = 0.021f, meanLowFreqRatio = 0.58f,
                    audioFilePath = File(clips, "none.wav").path,
                    label = if (it < 3) NearMissLabel.SNORE.name else NearMissLabel.NOT_SNORE.name
                ).let { miss -> if (it == 3) miss.copy(meanZcr = 0.34f, meanLowFreqRatio = 0.42f) else miss }
            )
        }
        db.errorLogDao().insertLog(
            ErrorLog(
                errorType = "MONITORING_INTERRUPTED", message = "Monitoring interrupted 02:14–07:00, then resumed.",
                diagnosticDetails = "BatteryOptimizationDisabled: false\nManufacturer: motorola", component = "SnoreDetectionService"
            )
        )
        context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("saveNearMisses", true).putBoolean("dynamicColor", false).commit()
        File(context.filesDir, "last_measurement.txt").writeText(
            (0 until 300).joinToString("\n") { "${45 + it * 7 % 35},${it % 40 > 30},${now - it * 1000}" }
        )
    }
}
