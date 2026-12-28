package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.RecordingSettings
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.data.withSummary
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer

/** Measurements without snoring: they have an entry, say what to do, and can be heard if the whole night was recorded. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h922dp-420dpi")
class QuietNightTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val recordings = SessionRecordingStore.directory(app)
    private var scenario: ActivityScenario<MainActivity>? = null
    private val start = System.currentTimeMillis() - 9 * HOUR

    @Before
    fun clear() {
        AppTestData.resetDatabase()
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.grantPermissions()
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000_000_000, 0) }
    }

    @After
    fun close() {
        scenario?.close()
        clear()
    }

    /** @param sounds how many were louder than the room, though none of them was a snore */
    private fun measure(millis: Long, sounds: Int, isRecorded: Boolean = false): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        val id = db.sessionDao().insertSession(
            MonitoringSession(startTime = start, endTime = start + millis, monitoredMinutes = millis / 60_000.0, backgroundDb = 30f, detectionSettings = DetectionConfig().toSnapshot(), appVersion = "2.0.0")
        )
        val points = List(sounds) { TracePoint(start + (it + 1) * millis / (sounds + 2), 0.8f, 8f + it % 9, 20f + it % 40, 1, Rejection.UNSTEADY) }
        db.traceDao().save(SessionTrace(id, TraceCodec.encode(Trace(start, points, List((millis / 60_000).toInt()) { 30f }))))
        if (isRecorded) {
            val folder = SessionRecordingStore.newRecording(recordings, start)
            for (part in start until start + millis step 20 * 60_000L) PcmFile(folder, "$part-${minOf(20 * 60_000L, start + millis - part)}").write(ShortArray(1600))
        }
    }

    private fun launch(mode: RecordingMode = RecordingMode.EPISODES) {
        val prefs = app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("dynamicColor", false).commit()
        AppTestData.preferList()
        RecordingSettings(mode).saveTo(prefs)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("no_snoring_text")
        compose.waitUntil(15_000) { model.history.value != null }
        compose.waitForIdle()
    }

    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario!!.onActivity { model = it.viewModels<SnoreViewModel>().value }
            return model
        }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) = compose.waitUntil(15_000) { exists(tag) }
    private fun says(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private val hint get() = compose.onNodeWithTag("no_snoring_text").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/quiet-$name.png") }
    }

    private fun openTimeline() {
        compose.onNodeWithTag("analyse_section_button").performScrollTo().performClick()
        waitFor("session_timeline")
        compose.waitForIdle()
    }

    private fun waitForHint(text: String) {
        compose.waitUntil(15_000) { hint.length > "No snoring was detected.".length }
        assertEquals(text, hint)
    }

    private val whatToDo = "No snoring was detected. The timeline shows why, and you can try other settings there."
    private val nothing = "Nothing stood out from the room."
    private val nothingFound = "No snoring was detected. $nothing"
    private val toHear = " To hear the sounds too, choose “Whole nights” in Settings under “Recordings”."

    @Test
    fun aNightWithoutSnoringSaysHowToFindOutMore() {
        measure(8 * HOUR, sounds = 300)
        launch()
        waitForHint(whatToDo + toHear)
        compose.onNodeWithTag("play_night_button").assertIsNotEnabled()
        assertEquals("No snoring, 8 h, not recorded", compose.onNodeWithTag("section_text", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString().replace('\u00A0', ' '))
        screenshot("dashboard")
        // To tune it at once, without any recording
        compose.onNodeWithTag("try_on_dashboard_button").performScrollTo().performClick()
        for (criterion in listOf("loudness", "likeness", "repetition")) assertTrue(exists("chart_$criterion") && exists("try_$criterion"))
        compose.onNodeWithTag("try_likeness").performScrollTo()
        screenshot("dashboard-trying")
        compose.onNodeWithTag("close_try_button").performScrollTo().performClick()
        openTimeline()
        waitFor("chart_likeness")
        assertTrue(says("Tap a sound to see its values."))
        assertFalse("There is nothing to listen to", says("where you want to listen"))
        compose.onNodeWithTag("try_settings_button").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("episode_list")
        assertTrue(says("No snoring was detected."))
        assertEquals("As an entry, and not once more above it", 1, compose.onAllNodes(hasText("8 h without snoring", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        screenshot("history")
    }

    @Test
    fun withoutAnySoundFromTheMicrophoneNobodyKnowsWhetherThereWasSnoring() {
        runBlocking {
            val end = start + 8 * HOUR
            val session = MonitoringSession(
                startTime = start, endTime = end, monitoredMinutes = 0.0, detectionSettings = DetectionConfig().toSnapshot(),
                gaps = SessionGap.encode(listOf(SessionGap(start, end, Gap.MICROPHONE)))
            )
            AppDatabase.getDatabase(app).sessionDao().insertSession(session.withSummary(emptyList()))
        }
        AppTestData.preferList()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("gap_note")
        assertTrue(says("No sound from the microphone for 8 h."))
        assertTrue("The chart says it too", says("Not monitored, 8\u00A0h, no sound from the microphone"))
        assertFalse(exists("no_snoring_text"))
        screenshot("dashboard-no-microphone")
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("episode_list")
        assertTrue(says("No sound from the microphone for 8 h."))
        assertTrue(says("8 h not monitored, because the microphone gave no sound"))
        assertFalse(says("No snoring was detected."))
        screenshot("history-no-microphone")
    }

    @Test
    fun whoRecordsWholeNightsNeedsNoAdviceToDoSo() {
        measure(8 * HOUR, sounds = 300)
        launch(RecordingMode.NIGHTS)
        waitForHint(whatToDo)
    }

    @Test
    fun aMeasurementOfSecondsHasAnEntryToo() {
        measure(20_000, sounds = 0)
        launch()
        waitForHint(nothingFound + toHear)
        screenshot("dashboard-seconds")
        assertTrue("The chart is there without a recording", exists("night_chart"))
        openTimeline()
        waitFor("chart_likeness")
        assertTrue(says(nothing))
        assertFalse(exists("play_night_button"))
        compose.onNodeWithTag("try_settings_button").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("episode_list")
        assertTrue(says("20 s without snoring"))
    }

    @Test
    fun aQuietWholeNightCanBeHeard() {
        measure(8 * HOUR, sounds = 0, isRecorded = true)
        launch(RecordingMode.NIGHTS)
        waitForHint(nothingFound)
        waitFor("play_night_button")
        assertFalse("There are no episodes to jump to", exists("next_episode_button"))
        screenshot("dashboard-whole-night")
        compose.onNodeWithTag("play_night_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.isPlaying.value }
        compose.onNodeWithTag("play_night_button").performClick()
        compose.waitUntil(5_000) { !model.isPlaying.value }

        openTimeline()
        waitFor("play_night_button")
        assertTrue(says(nothing))
        assertTrue(says("where you want to listen"))
        assertTrue(exists("try_settings_button"))
        screenshot("timeline-whole-night")
        compose.onNodeWithTag("play_night_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.isPlaying.value }
    }

    @Test
    fun aShortRecordingCanBeHeardAndDeleted() {
        measure(20_000, sounds = 0, isRecorded = true)
        // The hint is about this night, whatever is set for the next one
        launch(RecordingMode.EPISODES)
        waitForHint(nothingFound)
        openTimeline()
        waitFor("play_night_button")
        screenshot("timeline-seconds")
        compose.onNodeWithTag("play_night_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.isPlaying.value }

        compose.onNodeWithTag("delete_night_button").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_delete_button").performClick()
        compose.waitUntil(10_000) { SessionRecordingStore.list(recordings).isEmpty() && model.history.value!!.sessions.isEmpty() }
        assertFalse(model.isPlaying.value)
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
