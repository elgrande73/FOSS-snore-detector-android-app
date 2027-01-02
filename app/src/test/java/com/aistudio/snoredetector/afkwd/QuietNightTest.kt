package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsProperties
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
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.util.ReflectionHelpers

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
        mode.saveTo(prefs)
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
    private fun count(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size
    private val hint get() = compose.onNodeWithTag("no_snoring_text").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/quiet-$name.png") }
    }

    private fun openAnalysis() {
        compose.onNodeWithTag("analyse_section_button").performScrollTo().performClick()
        waitFor("night_analysis")
        compose.waitForIdle()
    }

    private fun waitForHint(text: String) {
        compose.waitUntil(15_000) { hint.length > "No snoring was detected.".length }
        assertEquals(text, hint)
    }

    private val whatToDo = "No snoring was detected. The analysis shows why, and you can try other settings there."
    private val nothing = "Nothing stood out from the room."
    private val nothingFound = "No snoring was detected. $nothing"
    private val toHear = " To hear the sounds too, choose “Whole nights” in Settings under “Recordings”."

    @Test
    fun aNightWithoutSnoringSaysHowToFindOutMore() {
        measure(8 * HOUR, sounds = 300)
        launch()
        waitForHint(whatToDo + toHear)
        compose.onNodeWithTag("play_night_button").assertIsNotEnabled()
        assertEquals("No snoring, 8 h, not recorded\nUnlike a snore", compose.onNodeWithTag("section_text", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString().replace('\u00A0', ' '))
        screenshot("dashboard")
        // To tune it at once, without any recording
        compose.onNodeWithTag("try_settings_button").performScrollTo().performClick()
        waitFor("selected_sound")
        for (criterion in listOf("loudness", "likeness", "repetition")) assertTrue(exists("chart_$criterion") && exists("try_$criterion"))
        assertTrue(says("Tap a sound to see why it counted or not."))
        screenshot("analysis")

        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("episode_list")
        assertTrue(says("No snoring was detected."))
        assertEquals("As an entry, and not once more above it", 1, compose.onAllNodes(hasText("No snoring, 8\u00A0h", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        screenshot("history")
    }

    /** See "What the app can't tell" in CONCEPT.md. */
    @Test
    fun everyNightWithoutSnoringSaysWhatThatDoesNotMean() {
        measure(8 * HOUR, sounds = 300)
        launch()
        waitFor("health_note")
        val note = "That doesn't rule out sleep apnea. Important warning signs are breathing pauses, waking up gasping, and being very sleepy during the day."
        assertEquals("On the dashboard", 1, count(note))
        openAnalysis()
        waitFor("health_note")
        assertEquals("In the analysis", 1, count(note))
        compose.onNodeWithTag("analysis_back_button").performClick()
        waitFor("episode_list")
        assertEquals("In the open night", 1, count(note))
        compose.onNodeWithTag("toggle_night_$start").performClick()
        compose.waitForIdle()
        assertEquals("Not in every line of History", 0, count(note))
        compose.onNodeWithTag("toggle_night_$start").performClick()
        // It leads to the right place in the Guide
        waitFor("see_a_doctor_button")
        compose.onNodeWithTag("see_a_doctor_button").performScrollTo().performClick()
        waitFor("guide_tab")
        assertTrue(says("See a doctor if one of these applies to you, whether you snore or not:"))
        assertFalse("The first steps are closed then", exists("guide_section_0_details"))
        compose.onNodeWithTag(AppTab.DASHBOARD.testTag).performClick()
        compose.onNodeWithTag(AppTab.GUIDE.testTag).performClick()
        waitFor("guide_section_0_details")
    }

    @Test
    fun aNightThatIsGoingOnIsNotOverYet() {
        measure(8 * HOUR, sounds = 300)
        launch()
        waitFor("health_note")
        val running = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
        running.value = 1
        try {
            compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
            waitFor("episode_list")
            assertFalse(exists("health_note"))
        } finally {
            running.value = null
        }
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
        waitFor("gap_microphone")
        assertEquals("Above the chart and below it", 2, count("Not monitored, 8\u00A0h (no sound from the microphone)"))
        assertFalse(exists("no_snoring_text"))
        assertFalse(exists("health_note"))
        screenshot("dashboard-no-microphone")
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("episode_list")
        assertEquals("For the night, and as its entry", 2, count("Not monitored, 8\u00A0h (no sound from the microphone)"))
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
        openAnalysis()
        waitFor("chart_likeness")
        assertTrue(says(nothing))
        compose.onNodeWithTag("play_night_button").assertIsNotEnabled()
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("episode_list")
        assertTrue(says("No snoring, 20\u00A0s"))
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

        openAnalysis()
        waitFor("play_night_button")
        assertTrue(says(nothing))
        screenshot("analysis-whole-night")
        compose.onNodeWithTag("play_night_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.isPlaying.value }
    }

    @Test
    fun aShortRecordingCanBeHeardAndDeleted() {
        measure(20_000, sounds = 0, isRecorded = true)
        // The hint is about this night, whatever is set for the next one
        launch(RecordingMode.EPISODES)
        waitForHint(nothingFound)
        openAnalysis()
        waitFor("play_night_button")
        screenshot("analysis-seconds")
        compose.onNodeWithTag("play_night_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.isPlaying.value }

        compose.onNodeWithTag(AppTab.DASHBOARD.testTag).performClick()
        waitFor("delete_section_button")
        compose.onNodeWithTag("play_night_button").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.isPlaying.value }
        compose.onNodeWithTag("delete_section_button").performScrollTo().performClick()
        compose.onNodeWithTag("delete_entry").performClick()
        compose.waitUntil(10_000) { SessionRecordingStore.list(recordings).isEmpty() && model.history.value!!.sessions.isEmpty() }
        assertFalse(model.isPlaying.value)
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
