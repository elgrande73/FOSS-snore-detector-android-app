package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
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
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The choice of who listens, the way to the AI model, and what the app says about nights that the AI has heard or not. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ListenerScreensTest {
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
        AppTestData.seed()
        FakeNetwork.prepare()
    }

    @After
    fun close() {
        scenario?.close()
        SessionRecordingStore.directory(app).deleteRecursively()
        FakeNetwork.forget(app)
        AppTestData.resetDatabase()
    }

    private fun launch(listener: Listener = Listener.CLASSIC) {
        DetectionSettings.save(prefs, DetectionConfig(listener = listener))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("last_night_card")
        // First of all, the app counts the nights with the settings in use
        val mark = NightCounter.markOf(DetectionConfig(listener = listener))
        compose.waitUntil(20_000) { model.history.value?.nights?.all { night -> night.sessions.all { it.recorded?.detectionSettings == mark } } == true }
        compose.waitForIdle()
    }

    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario!!.onActivity { model = it.viewModels<SnoreViewModel>().value }
            return model
        }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) = compose.waitUntil(15_000) { exists(tag) }
    private fun waitUntilGone(tag: String) = compose.waitUntil(15_000) { !exists(tag) }
    private fun text(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("\n").plain()
    private fun String.plain() = replace(Regex("[\\u202f\\u00a0]"), " ")
    private fun textsIn(tag: String): List<String> {
        val texts = ArrayList<String>()
        fun look(node: androidx.compose.ui.semantics.SemanticsNode) {
            texts += node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.toString().plain() }
            node.children.forEach(::look)
        }
        look(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
        return texts
    }

    private fun press(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun scrollTo(tag: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))

    private fun openDetection() {
        press(AppTab.SETTINGS.testTag)
        scrollTo("section_detection")
        press("section_detection")
        scrollTo("listener_card")
    }

    private fun openAnalysis() {
        press(AppTab.DASHBOARD.testTag)
        scrollTo("last_night_card")
        compose.onNodeWithTag("try_settings_button").performScrollTo().performClick()
        waitFor("selected_sound")
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot()).let { all -> all[all.fetchSemanticsNodes().size - 1] }.captureRoboImage("$it/listener-$name.png") }
    }

    private fun apply() {
        press("apply_tried_button")
        compose.waitUntil(20_000) { model.applied.value != null }
        compose.waitForIdle()
    }

    @Test
    fun whoeverNeedsTheModelIsLedToIt() {
        launch()
        assertFalse("Nobody has to know about it", exists("model_missing_card"))
        openDetection()
        compose.onNodeWithTag("section_detection").assertTextContains("Classic, balanced")
        compose.onNodeWithTag("listener_classic").assertIsSelected()
        assertEquals("AI model: not on this phone yet, one download of 4.1 MB", text("model_text"))
        screenshot("settings-without")
        press("listener_together")
        waitFor("get_model_dialog")
        screenshot("get-model")
        assertEquals("Nothing has changed yet", null, model.tried.value)

        compose.onNodeWithTag("download_model_button").performScrollTo().performClick()
        val browser = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW to EarModel.URL, browser.action to browser.dataString)
        compose.onNodeWithTag("choose_model_button").performScrollTo().performClick()
        val picker = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_OPEN_DOCUMENT to "*/*", picker.action to picker.type)
        assertEquals("content://com.android.externalstorage.documents/document/primary%3ADownload", picker.extras!!.get(DocumentsContract.EXTRA_INITIAL_URI).toString())

        FakeNetwork.offer(app, "something else".byteInputStream())
        model.ear.install(FakeNetwork.CHOSEN)
        waitFor("model_problem")
        assertEquals("This is another file, or the download was not complete. The right one is called yamnet.tflite and has 4.1 MB.", text("model_problem"))
        screenshot("wrong-file")

        FakeNetwork.offer(app)
        model.ear.install(FakeNetwork.CHOSEN)
        waitUntilGone("get_model_dialog")
        compose.onNodeWithTag("listener_together").assertIsSelected()
        assertEquals("AI model: on this phone", text("model_text"))
        // As with every other setting, it is tried first. The nights so far were heard without the AI
        assertEquals("Not applied yet. Night of Sep 20, 2026:\nNothing changes here, because the AI has not heard this night.", textsIn("tried_settings_text").joinToString("\n"))
        screenshot("settings-with")
        assertEquals(Listener.CLASSIC, DetectionSettings.load(prefs).listener)
        apply()
        assertEquals(Listener.TOGETHER, DetectionSettings.load(prefs).listener)
        press(AppTab.DASHBOARD.testTag)
        compose.onNode(hasText("Detection: together, balanced", substring = true)).assertExists()
        assertFalse(exists("model_missing_card"))
    }

    @Test
    fun whoeverGivesUpKeepsClassic() {
        launch()
        openDetection()
        press("listener_trained_ear")
        waitFor("get_model_dialog")
        compose.onNodeWithText("Cancel").performClick()
        waitUntilGone("get_model_dialog")
        compose.onNodeWithTag("listener_classic").assertIsSelected()
        assertFalse(exists("tried_settings"))
        // The button leads there as well, and then nobody is chosen
        compose.onNodeWithTag("get_model_button").performScrollTo().performClick()
        waitFor("get_model_dialog")
        FakeNetwork.offer(app)
        model.ear.install(FakeNetwork.CHOSEN)
        waitUntilGone("get_model_dialog")
        compose.onNodeWithTag("listener_classic").assertIsSelected()
        assertFalse(exists("tried_settings"))
        press("listener_trained_ear")
        compose.onNodeWithTag("listener_trained_ear").assertIsSelected()
        assertTrue("Now it can be chosen at once", exists("tried_settings") && !exists("get_model_dialog"))
    }

    @Test
    fun theCriteriaSayHowTheChosenOneJudges() {
        FakeNetwork.install(app)
        launch()
        openDetection()
        scrollTo("criterion_likeness")
        press("criterion_likeness_info")
        assertTrue(text("criterion_likeness_details"), text("criterion_likeness_details").startsWith("Every sound starts at 100%"))
        scrollTo("listener_card")
        press("listener_together")
        scrollTo("criterion_likeness")
        assertTrue(text("criterion_likeness_details").let { it.startsWith("The AI says how much") && "two thirds" in it && "Every sound starts at 100%" in it })
        scrollTo("listener_card")
        press("listener_trained_ear")
        scrollTo("criterion_likeness")
        assertTrue(text("criterion_likeness_details").let { it.startsWith("The AI says how much a sound is like the snoring it has learned from.") && "100%" !in it })
    }

    @Test
    fun aPhoneThatCannotRunTheModelSaysSo() {
        EarModel.isSupported = { false }
        launch(Listener.TOGETHER)
        assertEquals("The settings can come from another phone", true, exists("model_missing_card"))
        assertFalse(exists("get_missing_model_button"))
        openDetection()
        compose.onNodeWithTag("listener_classic").assertIsEnabled()
        for (listener in listOf("listener_together", "listener_trained_ear")) compose.onNodeWithTag(listener).assertIsNotEnabled()
        compose.onNodeWithText("The AI doesn't work with the processor of this phone.", substring = true).assertExists()
        assertFalse(exists("get_model_button"))
    }

    @Test
    fun theDashboardSaysThatTheModelIsMissing() {
        launch(Listener.TOGETHER)
        assertEquals("The AI model is missing on this phone. Until it is there, Classic judges alone.", textsIn("model_missing_card").first())
        screenshot("model-missing")
        press("get_missing_model_button")
        waitFor("get_model_dialog")
        FakeNetwork.offer(app)
        model.ear.install(FakeNetwork.CHOSEN)
        waitUntilGone("model_missing_card")
        assertFalse(exists("get_model_dialog"))
        assertFalse("The choice was there already", exists("tried_settings"))
    }

    private fun points(session: Long): List<TracePoint> = runBlocking { TraceCodec.decode(db.traceDao().get(session)!!.data)!!.points }

    /** The AI takes some sounds for snoring that Classic doesn't, and hears talking in others. */
    private fun hear(session: Long) = AppTestData.hear(session) { sound ->
        when {
            sound.likeness >= 55 -> Hearing(88)
            sound.likeness >= 30 -> Hearing(72)
            else -> Hearing(12, SoundWord.TALKING)
        }
    }

    @Test
    fun theAnalysisShowsWhatEachOfThemFinds() {
        FakeNetwork.install(app)
        hear(3)
        launch()
        openAnalysis()
        compose.waitUntil(15_000) { textsIn("finds_trained_ear").last() != "–" }
        val found = listOf("classic", "together", "trained_ear").map { textsIn("finds_$it") }
        assertEquals(listOf("Classic", "Together", "Trained ear"), found.map { it.first() })
        assertEquals("As on every other screen", "8 min 32 s", found[0].last())
        assertEquals("${found.map { it.last() }}", 3, found.map { it.last() }.distinct().size)
        compose.onNodeWithTag("finds_classic").performScrollTo().assertIsSelected()
        for ((name, texts) in listOf("together", "trained_ear", "classic") zip listOf(found[1], found[2], found[0])) {
            choose(name)
            compose.onNodeWithTag("finds_$name").assertIsSelected()
            assertTrue("$name: ${text("found_text")}", text("found_text").startsWith("${texts.last()} of snoring"))
        }
        assertFalse("Back to the one in use", exists("tried_settings"))
        choose("together")
        compose.onNodeWithTag("finds_classic").assertIsNotSelected()
        screenshot("analysis")

        // The numbers follow the sliders
        compose.onNodeWithTag("try_loudness").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        compose.waitUntil(15_000) { textsIn("finds_classic").last() != "8 min 32 s" }
        assertNotEquals(found[1].last(), textsIn("finds_together").last())
        assertTrue(text("found_text").startsWith("${textsIn("finds_together").last()} of snoring"))
    }

    private fun choose(listener: String) {
        compose.onNodeWithTag("finds_$listener").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun select(sound: TracePoint) {
        scenario!!.onActivity { it.viewModels<SnoreViewModel>().value.movePlayLine(sound.startMillis - 250, null) }
        compose.waitForIdle()
    }

    @Test
    fun aSoundSaysWhatBothThinkOfIt() {
        FakeNetwork.install(app)
        hear(3)
        launch(Listener.TOGETHER)
        openAnalysis()
        val points = points(3)
        val talking = points.first { it.hearing?.word != null && it.loudness >= 7 }
        select(talking)
        assertEquals("Not counted: sounds like talking.", text("sound_text"))
        val both = Regex("Snore likeness (\\d+)%: AI 12%, Classic (\\d+)%\nRepetition (\\d+): AI 1, Classic (\\d+)").find(textsIn("selected_sound").joinToString("\n"))
        assertEquals(textsIn("selected_sound").toString(), listOf((2 * 12 + talking.classic.likeness) / 3, talking.classic.likeness, (2 + talking.classic.series) / 3, talking.classic.series), both!!.destructured.toList().map { it.toInt() })
        screenshot("word")
        // Classic has a reason of its own
        choose("classic")
        select(talking)
        assertTrue(text("sound_text"), text("sound_text").startsWith("Not counted: ") && "talking" !in text("sound_text"))
        assertTrue("Both can still be compared", textsIn("selected_sound").any { "AI 12%" in it })
        val quiet = points.first { it.hearing?.word != null && it.loudness < 7 }
        choose("together")
        select(quiet)
        assertEquals("What it sounds like doesn't matter then", "Not counted: too quiet compared with the room.", text("sound_text"))
    }

    @Test
    fun aNightThatTheAiHasNotHeardSaysSo() {
        FakeNetwork.install(app)
        hear(2)
        launch(Listener.TOGETHER)
        waitFor("night_by_classic")
        openAnalysis()
        waitFor("night_not_heard")
        assertEquals("The AI has not heard this night, so Classic judges it.", text("night_not_heard"))
        assertFalse("There is nothing to compare", exists("finds_classic"))
        assertFalse("It was not recorded", exists("old_nights_button"))
        select(points(3).first { !it.isSnore })
        assertFalse(textsIn("selected_sound").any { "AI" in it })
        compose.onNodeWithTag("analysis_back_button").performScrollTo().performClick()
        compose.waitForIdle()
        press(AppTab.HISTORY.testTag)
        val nights = model.history.value!!.nights
        assertEquals(listOf(true, false, true), nights.map { it.summary!!.lacksNetwork })
        waitFor("night_by_classic")
    }

    /** Whoever wants to compare all three in an older night finds the way there, whoever is chosen. */
    @Test
    fun theAnalysisLeadsToTheOlderNights() {
        FakeNetwork.install(app)
        val session = runBlocking { db.sessionDao().getSession(3)!! }
        PcmFile(SessionRecordingStore.newRecording(SessionRecordingStore.directory(app), session.startTime), "${session.startTime}-${session.endTime - session.startTime}").write(ShortArray(16_000 * 60))
        launch()
        openAnalysis()
        waitFor("old_nights_button")
        compose.onNodeWithText("It was recorded completely, so the AI can still listen to it.").performScrollTo()
        screenshot("not-heard")
        compose.onNodeWithTag("old_nights_button").performScrollTo().performClick()
        waitFor("old_nights_stop")
        assertTrue(OldNightsJob.isPlanned(app))
        // What the job does as soon as the phone is charging
        AppTestData.hear(3) { Hearing(88) }
        waitFor("finds_trained_ear")
        assertFalse(exists("night_not_heard"))
    }

    @Test
    fun aboutTheModelTellsWhatItCostsAndHearsOlderNights() {
        FakeNetwork.install(app)
        launch(Listener.TOGETHER)
        // One of the nights was recorded as a whole
        val session = runBlocking { db.sessionDao().getSession(1)!! }
        PcmFile(SessionRecordingStore.newRecording(SessionRecordingStore.directory(app), session.startTime), "${session.startTime}-${session.endTime - session.startTime}").write(ShortArray(1600))
        openDetection()
        compose.onNodeWithTag("about_model_button").performScrollTo().performClick()
        waitFor("old_nights")
        val texts = textsIn("about_model_dialog")
        assertTrue("$texts", listOf("Storage", "4.1 MB", "about 25 MB", "about 1 min", "under 1%", "1 older night").all { it in texts })
        assertTrue(texts.any { it.startsWith("It was recorded completely, so the AI can still listen to it. That takes about 1 min and goes on") })
        screenshot("about")
        compose.onNodeWithTag("old_nights_button").performScrollTo().performClick()
        waitFor("old_nights_progress")
        assertEquals("Goes on as soon as the phone is charging.", text("old_nights_progress"))
        assertTrue(OldNightsJob.isPlanned(app))
        compose.onNodeWithTag("old_nights_stop").performScrollTo().performClick()
        waitFor("old_nights_button")
        assertFalse(OldNightsJob.isPlanned(app))
    }

    @Test
    fun whoeverRemovesTheModelKeepsWhatItSaid() {
        FakeNetwork.install(app)
        hear(3)
        launch(Listener.TOGETHER)
        val before = model.history.value!!.nights.first().snoringSeconds
        openDetection()
        compose.onNodeWithTag("about_model_button").performScrollTo().performClick()
        waitFor("remove_model_button")
        press("remove_model_button")
        compose.onNodeWithText("Remove the AI model?").assertExists()
        press("confirm_delete_button")
        assertEquals(EarState.Missing, model.ear.state.value)
        assertFalse(exists("about_model_dialog"))
        compose.onNodeWithTag("listener_together").assertIsSelected()
        press(AppTab.DASHBOARD.testTag)
        waitFor("model_missing_card")
        assertEquals(before, model.history.value!!.nights.first().snoringSeconds, 0.0)
        assertFalse("This night was heard", exists("night_by_classic"))
    }
}
