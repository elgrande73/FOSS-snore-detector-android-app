package com.aistudio.snoredetector.afkwd

import android.content.Context
import android.os.PowerManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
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
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Makes the screenshots of the store page from the real app, with invented nights. To renew them:
 *
 *     STORE_SCREENSHOTS=1 ./gradlew testDebugUnitTest --tests '*StoreScreenshots' -Proborazzi.test.record=true
 *
 * They appear in the order of their names. F-Droid never deletes a picture that it once had
 * (https://gitlab.com/fdroid/fdroidserver/-/work_items/490), it only replaces one with the same name. So the last three
 * have the names of those of version 1. Never rename or remove one, only replace it.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StoreScreenshots(private val language: String) {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val folder = File("../fastlane/metadata/android/$language/images/phoneScreenshots")
    private val usualLocale = Locale.getDefault()

    @After
    fun reset() {
        AppTestData.pretendMonitoring(false)
        AppTestData.resetDatabase()
        FakeNetwork.forget(RuntimeEnvironment.getApplication())
        Locale.setDefault(usualLocale)
    }

    @Test
    fun make() {
        assumeTrue(System.getenv("STORE_SCREENSHOTS") != null)
        folder.mkdirs()
        Locale.setDefault(Locale.forLanguageTag(language))
        useScreen(isDark = false)
        AppTestData.resetDatabase()
        AppTestData.grantPermissions()
        // As on a new phone: the AI works there, but its file is not there yet
        FakeNetwork.prepare()
        seed()

        inApp("1_last_night") { waitFor("play_loudest_button") }
        inApp("2_monitoring", isDark = true) {
            AppTestData.pretendMonitoring(true, isCounted = true)
            waitFor("live_chart")
        }
        inApp("3_analysis") {
            waitFor("analyse_section_button")
            compose.onNodeWithTag("analyse_section_button").performClick()
            waitFor("chart_likeness")
            compose.onNodeWithTag("chart_likeness").performTouchInput { click(Offset(width * 0.46f, height * 0.12f)) }
        }
        inApp("Screenshot_Snore Detector_2") {
            compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
            waitFor("night_charts")
        }
        inApp("Screenshot_Snore Detector_3") {
            compose.onNodeWithTag(AppTab.STATISTICS.testTag).performClick()
            waitFor("score_trend_chart")
        }
        inApp("Screenshot_Snore Detector_4") {
            compose.onNodeWithTag(AppTab.SETTINGS.testTag).performClick()
            compose.onNodeWithTag("section_detection").performClick()
            compose.onNodeWithTag("settings_list").performScrollToIndex(2)
        }
    }

    private fun inApp(name: String, isDark: Boolean = false, steps: () -> Unit) {
        useScreen(isDark)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        steps()
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("$folder/$name.png")
        AppTestData.pretendMonitoring(false)
        scenario.close()
    }

    /** 1080 x 2340 pixels, as many phones have. */
    private fun useScreen(isDark: Boolean) =
        RuntimeEnvironment.setQualifiers("${language.replace("-", "-r")}-w411dp-h891dp-port-${if (isDark) "night" else "notnight"}-420dpi")

    private fun waitFor(tag: String) = compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    /** Some weeks of nights that differ as real ones do. */
    private fun seed(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, true)
        context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().putBoolean("dynamicColor", false)
            .putString(ClipStorage.KEY, KeepRecordings.MONTH.name).commit()
        val (alcohol, side) = context.resources.getStringArray(R.array.suggested_tags)
        val db = AppDatabase.getDatabase(context)
        val recordings = SessionRecordingStore.directory(context).also { it.deleteRecursively() }
        val lastEvening = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 22); set(Calendar.MINUTE, 52); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            while (timeInMillis + 8 * HOUR > System.currentTimeMillis()) add(Calendar.DATE, -1)
        }.timeInMillis
        val random = Random(7)
        for (night in 1..NIGHTS) {
            val start = lastEvening - (NIGHTS - night) * 24 * HOUR + random.nextLong(-25, 25) * MINUTE * (if (night == NIGHTS) 0 else 1)
            val tag = when { night % 7 == 5 -> alcohol; night % 4 == 0 -> side; else -> null }
            val share = (0.20 - 0.10 * night / NIGHTS + (if (tag == alcohol) 0.12 else 0.0) - (if (tag == side) 0.05 else 0.0) + 0.05 * random.nextDouble()).coerceAtLeast(0.03)
            val length = (7.2 + random.nextDouble()) * HOUR
            val phases = 5 + random.nextInt(4)
            val points = ArrayList<TracePoint>()
            val events = ArrayList<SnoreEvent>()
            for (phase in 0 until phases) {
                val from = start + ((phase + 0.35 + 0.4 * random.nextDouble()) * length / phases).toLong()
                val until = from + (share * length / phases * (0.5 + random.nextDouble())).toLong()
                val loudness = 11f + 11 * random.nextFloat() + (if (tag == alcohol) 3 else 0)
                val snores = generateSequence(from) { it + 3_700 + random.nextLong(900) }.takeWhile { it < until }.mapIndexed { i, time ->
                    val wave = 3f * sin(i / 9f)
                    TracePoint(time, 1f + 0.8f * random.nextFloat(), loudness + wave + 3 * random.nextFloat(), 97f - 26 * random.nextFloat() * random.nextFloat(), i + 1, null)
                }.toList()
                points += snores
                events += SnoreEvent(
                    timestamp = from, durationSeconds = (until - from) / 1000.0, maxDb = 30f + loudness, peakDb = 36f + loudness,
                    aboveRoomDb = loudness, likeness = snores.map { it.likeness }.average().toFloat(), snoreCount = snores.size
                )
                PcmFile(SessionRecordingStore.newRecording(recordings, start, isWhole = false), "${from - 1_000}-${until - from + 2_000}").write(ShortArray(1600))
            }
            var time = start + MINUTE
            while (time < start + length) {
                time += (if (random.nextInt(8) == 0) 4_000L else 40_000L) + random.nextLong(60_000)
                if (events.any { time in it.timestamp - 5_000..it.timestamp + (it.durationSeconds * 1000).toLong() }) continue
                val likeness = 70 * random.nextFloat()
                points += TracePoint(
                    time, 0.3f + random.nextFloat(), 6f + 16 * random.nextFloat() * random.nextFloat(), likeness, 1 + random.nextInt(2),
                    if (likeness < 55) Rejection.UNSTEADY else Rejection.NOT_REPEATED
                )
            }
            val session = db.sessionDao().insertSession(
                MonitoringSession(
                    id = night.toLong(), startTime = start, endTime = start + length.toLong(), monitoredMinutes = length / MINUTE,
                    snoreEventCount = events.size, totalSnoreMinutes = events.sumOf { it.durationSeconds } / 60, longestEpisodeSeconds = events.maxOf { it.durationSeconds },
                    avgPeakDb = 46f, maxPeakDb = 58f, backgroundDb = 30f, detectionSettings = DetectionConfig().toSnapshot(), appVersion = "2.0.0", tags = tag,
                    aboveRoomDb = events.map { it.aboveRoomDb!! }.average().toFloat(), mediaGapMinutes = 0.0, microphoneGapMinutes = 0.0
                )
            )
            db.traceDao().save(SessionTrace(session, TraceCodec.encode(Trace(start, points.sortedBy { it.startMillis }, List((length / MINUTE).toInt()) { 29f + it % 3 }))))
            events.forEach { db.snoreDao().insertEvent(it.copy(sessionId = session)) }
        }
        NightCounter(context).update()
    }

    companion object {
        private const val NIGHTS = 34
        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages() = listOf("en-US", "de-DE")
    }
}
