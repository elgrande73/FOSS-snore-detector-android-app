package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.SetupCheckState
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SetupCheckAccumulator
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** One set of settings for all nights, and other ones that can be tried on every screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h922dp-420dpi")
class TriedSettingsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db get() = AppDatabase.getDatabase(app)
    private val prefs = app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        SessionRecordingStore.directory(app).deleteRecursively()
        AppTestData.grantPermissions()
    }

    @After
    fun close() {
        scenario?.close()
        SessionRecordingStore.directory(app).deleteRecursively()
        AppTestData.resetDatabase()
    }

    private fun launch(hasNights: Boolean = true) {
        if (hasNights) AppTestData.seed() else prefs.edit().clear().putBoolean("dynamicColor", false).commit()
        scenario = ActivityScenario.launch(MainActivity::class.java)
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
    private fun text(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("\n").replace('\u00a0', ' ')
    private fun open(tab: AppTab) {
        // The app can still be opening
        waitFor(tab.testTag)
        compose.onNodeWithTag(tab.testTag).performClick()
    }

    private fun openDetection() {
        open(AppTab.SETTINGS)
        compose.onNodeWithTag("section_detection").performScrollTo().performClick()
        // The last night has to be read first
        compose.waitUntil(15_000) { model.history.value != null }
        // Below the card with the three listeners
        scrollTo("preset_picker")
    }

    private fun scrollTo(tag: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))

    private fun openAnalysis() {
        open(AppTab.HISTORY)
        waitFor("episode_list")
        compose.onAllNodes(hasText("Analysis"))[0].performClick()
        waitFor("chart_likeness")
    }

    private fun apply() {
        compose.onNodeWithTag("apply_tried_button").performClick()
        compose.waitUntil(20_000) { model.applied.value != null }
        compose.waitForIdle()
    }

    /** When there was snoring, by the start of the session. */
    private fun snoring(): Map<Long, List<LongRange>> = runBlocking {
        val events = db.snoreDao().getAllEvents().first()
        db.sessionDao().getAllSessionsOnce().associate { session -> session.startTime to events.filter { it.sessionId == session.id }.map { it.timestamp..it.endMillis }.sortedBy { it.first } }
    }

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/tried-$name.png") }
    }

    @Test
    fun theSameSettingsAreTriedOnEveryScreen() {
        launch()
        val before = snoring()
        openDetection()
        assertFalse(exists("tried_settings"))
        compose.onNodeWithTag("preset_SENSITIVE").performClick().assertIsSelected()
        waitFor("tried_settings")
        compose.waitUntil(15_000) { "instead of" in text("tried_settings_text") }
        val (title, time, episodes) = text("tried_settings_text").split("\n")
        assertEquals("Not applied yet. Night of Sep 20, 2026:", title)
        assertTrue(time, time.endsWith(" of snoring instead of 8 min 32 s"))
        assertTrue(episodes, episodes.endsWith(" episodes instead of 8"))
        compose.onNodeWithTag("section_detection").assertTextContains("Classic, sensitive, not applied yet")
        screenshot("settings")

        openAnalysis()
        compose.onNodeWithTag("preset_SENSITIVE").performScrollTo().assertIsSelected()
        assertEquals("The same night, so the same result", listOf("Not applied yet. In this night:", time, episodes), text("tried_settings_text").split("\n"))
        compose.onNodeWithTag("try_repetition").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        compose.waitForIdle()
        screenshot("analysis")

        openDetection()
        scrollTo("criterion_repetition")
        compose.onNodeWithText("At least 5 in a row").assertIsDisplayed()
        assertEquals("Nothing has changed yet", before, snoring())
        assertEquals(DetectionConfig(), DetectionSettings.load(prefs))
        compose.onNodeWithTag("reset_tried_button").performClick()
        assertFalse(exists("tried_settings"))
        compose.onNodeWithText("At least 3 in a row").assertIsDisplayed()
    }

    @Test
    fun applyingCountsAllNightsAgainAndCanBeUndone() {
        launch()
        val before = snoring()
        val last = before.keys.max()
        fun shown() = model.history.value!!.nights.first().events.map { it.timestamp..it.endMillis }
        openDetection()
        compose.onNodeWithTag("preset_SENSITIVE").performClick()
        apply()
        assertFalse(exists("tried_settings"))
        compose.onNodeWithText("All 3 nights are counted with these settings now.").assertIsDisplayed()
        screenshot("applied")
        val after = snoring()
        assertEquals(before.keys, after.keys)
        for (night in before.keys) assertTrue("Every night has more snoring", after[night]!!.size > before[night]!!.size)
        assertEquals(DetectionPreset.SENSITIVE.applyTo(DetectionConfig()), DetectionSettings.load(prefs))

        // Every screen says the same, and the message goes along
        open(AppTab.HISTORY)
        waitFor("episode_list")
        compose.waitUntil(15_000) { shown() == after[last] }
        assertEquals("What was recorded can still be heard", 6, model.history.value!!.nights.first().sound!!.parts.size)
        compose.waitUntil(15_000) { model.nights.value.isEmpty() || model.nights.value.last().snoreEventCount == after[last]!!.size }
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(20_000) { snoring() == before && !model.isCounting.value && shown() == before[last] }
        assertEquals(DetectionConfig(), DetectionSettings.load(prefs))
        assertNull("It is as if nothing had happened", model.tried.value ?: model.applied.value)
    }

    /** Otherwise it would cover the buttons. */
    @Test
    fun theMessageGoesWhenSomethingElseIsTried() {
        launch()
        openDetection()
        compose.onNodeWithTag("preset_SENSITIVE").performClick()
        apply()
        // Up from under the message
        scrollTo("criterion_loudness")
        compose.onNodeWithTag("preset_LOUD_ONLY").performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("Undo")).fetchSemanticsNodes().isEmpty() }
        apply()
        assertEquals(DetectionPreset.LOUD_ONLY.applyTo(DetectionConfig()), DetectionSettings.load(prefs))
    }

    @Test
    fun nightsOfVersionOneStayAsTheyWere() {
        AppTestData.seed()
        val old = 1_780_000_000_000L
        val event = SnoreEvent(timestamp = old + 60_000, durationSeconds = 8.0, maxDb = 61f, maxRms = 0.2f)
        runBlocking {
            val session = db.sessionDao().insertSession(MonitoringSession(startTime = old, endTime = old + 100_000, monitoredMinutes = 0.0, snoreEventCount = 1, isBackfilled = true))
            db.snoreDao().insertEvent(event.copy(sessionId = session))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        openDetection()
        compose.onNodeWithTag("preset_LOUD_ONLY").performClick()
        apply()
        compose.onNodeWithText("All 3 nights since version 2.0 are counted with these settings now.").assertIsDisplayed()
        assertEquals(listOf(event.timestamp..event.endMillis), snoring()[old])
    }

    /** The night of the update from version 1, and an episode whose session could not be stored. */
    @Test
    fun aNightCanHaveEpisodesWhoseSoundsNobodyKnows() {
        AppTestData.seed()
        val old = runBlocking {
            val start = db.sessionDao().getAllSessionsOnce().maxOf { it.startTime }
            val session = db.sessionDao().insertSession(MonitoringSession(startTime = start - 7_200_000, endTime = start - 7_100_000, monitoredMinutes = 0.0, snoreEventCount = 1, isBackfilled = true))
            listOf(SnoreEvent(timestamp = start - 7_200_000, durationSeconds = 60.0, maxDb = 61f, maxRms = 0.2f, sessionId = session), SnoreEvent(timestamp = start - 3_600_000, durationSeconds = 30.0, maxDb = 50f))
                .onEach { db.snoreDao().insertEvent(it) }.map { it.timestamp..it.endMillis }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        openDetection()
        compose.onNodeWithTag("preset_SENSITIVE").performClick()
        compose.waitUntil(15_000) { "instead of" in text("tried_settings_text") }
        val (_, time, episodes) = text("tried_settings_text").split("\n")
        assertTrue("With the minute and a half of the other two: $time", time.endsWith(" of snoring instead of 10 min"))
        assertTrue(episodes, episodes.endsWith(" episodes instead of 10"))
        openAnalysis()
        assertEquals(listOf("Not applied yet. In this night:", time, episodes), text("tried_settings_text").split("\n"))
        assertTrue("Every place counts them", text("found_text").startsWith("${time.substringBefore(" instead")}\n${episodes.substringBefore(" instead")}, "))
        apply()
        compose.waitUntil(15_000) { model.history.value!!.nights.first().events.size == episodes.substringBefore(' ').toInt() }
        assertEquals("They are still there", old, model.history.value!!.nights.first().events.map { it.timestamp..it.endMillis }.filter { it in old })
    }

    @Test
    fun withoutANightThereIsNothingToCompare() {
        launch(hasNights = false)
        openDetection()
        compose.onNodeWithTag("break_60").performScrollToInList("episode_end").performClick()
        assertEquals("Not applied yet.", text("tried_settings_text"))
        apply()
        compose.onNodeWithText("These settings are in use now.").assertIsDisplayed()
        assertEquals(60, DetectionSettings.load(prefs).maxBreak)
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performScrollToInList(item: String) = also { scrollTo(item) }

    /** Its sounds are like those of a very short night. */
    @Test
    fun theSetupTestUsesWhatIsShownAndItsSuggestionIsOnlyTried() {
        launch()
        // Snores that are ten dB above the room
        val samples = TestSounds(40.0).snoring(11.0, 32.0, period = 3.0, level = 40.0).samples()
        val accumulator = SetupCheckAccumulator(7f)
        for (from in 0..samples.size - 1024 step 1024) accumulator.add(samples.copyOfRange(from, from + 1024), 1024)
        openDetection()
        scenario!!.onActivity {
            model.tryDetection(DetectionConfig(minLoudness = 18f))
            ReflectionHelpers.getField<MutableStateFlow<SetupCheckState>>(model.setupCheck, "_state").value = SetupCheckState.Finished(accumulator.finish())
        }
        compose.waitForIdle()
        scrollTo("setup_check_card")
        assertTrue(text("setup_check_verdict"), text("setup_check_verdict").startsWith("Your test sounds don't count as snores: too quiet"))
        val offer = text("setup_check_try_suggestion")
        assertTrue(offer, Regex("Try at least \\d+ dB above the room").matches(offer))
        screenshot("setup-test")
        compose.onNodeWithTag("setup_check_try_suggestion").performClick()
        compose.waitForIdle()
        assertEquals("The result follows", "Your test sounds count as snores.", text("setup_check_verdict"))
        assertFalse(exists("setup_check_try_suggestion"))
        scrollTo("criterion_loudness")
        compose.onNodeWithText(offer.removePrefix("Try ").replaceFirstChar { it.uppercase() }).assertIsDisplayed()
        assertEquals("Only tried", DetectionConfig(), DetectionSettings.load(prefs))
        // And with the slider in Settings
        compose.onNodeWithTag("reset_tried_button").performClick()
        scrollTo("setup_check_card")
        assertEquals("Your test sounds count as snores.", text("setup_check_verdict"))
    }

    @Test
    fun aTrialSurvivesARotation() {
        launch()
        openDetection()
        compose.onNodeWithTag("preset_SENSITIVE").performClick()
        scenario!!.recreate()
        waitFor("tried_settings")
        assertEquals(DetectionPreset.SENSITIVE.applyTo(DetectionConfig()), model.tried.value)
        assertEquals("The nights are marked as counted with what is in use", listOf(NightCounter.markOf(DetectionConfig())), runBlocking { db.sessionDao().getAllSessionsOnce().map { it.detectionSettings!! }.distinct() })
    }
}
