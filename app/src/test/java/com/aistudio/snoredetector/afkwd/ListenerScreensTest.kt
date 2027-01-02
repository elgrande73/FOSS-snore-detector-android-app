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
import com.aistudio.snoredetector.afkwd.data.Details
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
import com.aistudio.snoredetector.afkwd.schedule.OldNightsProgress
import com.aistudio.snoredetector.afkwd.service.AiInSession
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.util.ReflectionHelpers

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

    private fun chooseAiAlone() {
        scrollTo("ai_alone_card")
        press("ai_alone_switch")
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
        compose.waitUntil(15_000) { "older" in text("what_ai_will_hear") }
        assertEquals(
            "From then on, the AI listens along every night, whatever is recorded. Your 3 older nights stay with Classic, because they were not recorded as a whole.",
            text("what_ai_will_hear")
        )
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
        assertEquals(
            "\"Classic with AI\" judges every new night. Classic still judges your 3 older nights, because the AI has not heard them.",
            textsIn("applied_settings").first { "Classic with AI" in it }
        )
        assertFalse("There is nothing to listen to", OldNightsJob.isPlanned(app))
        press(AppTab.DASHBOARD.testTag)
        assertEquals("Classic with AI. Records only the episodes.", text("start_summary"))
        assertFalse(exists("model_missing_card"))
    }

    @Test
    fun whoeverGivesUpKeepsClassic() {
        launch()
        openDetection()
        scrollTo("ai_alone_card")
        compose.onNodeWithTag("ai_alone_switch").assertIsNotEnabled()
        compose.onNodeWithText("Set up \"Classic with AI\" first.", substring = true).assertExists()
        scrollTo("listener_card")
        press("listener_together")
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
        assertFalse("Few people need it, so it is below the fine-tuning", exists("listener_trained_ear"))
        chooseAiAlone()
        assertTrue("Now it can be chosen at once", exists("tried_settings") && !exists("get_model_dialog"))
        scrollTo("fine_tuning")
        compose.onNodeWithTag("fine_tuning").assertTextContains("AI alone")
        scrollTo("listener_card")
        compose.onNodeWithTag("listener_trained_ear").assertIsSelected()
        scrollTo("ai_alone_card")
        press("ai_alone_switch")
        assertEquals("Both are left", Listener.TOGETHER, model.tried.value?.listener)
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
        chooseAiAlone()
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
        compose.onNodeWithTag("listener_together").assertIsNotEnabled()
        compose.onNodeWithText("The AI doesn't work with the processor of this phone.", substring = true).assertExists()
        assertFalse(exists("get_model_button"))
        scrollTo("criteria_intro")
        assertFalse(exists("ai_alone_card"))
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
        assertEquals(listOf("Classic", "Classic with AI", "AI"), found.map { it.first() })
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
        compose.waitUntil(15_000) { text("sound_text") != "Tap a sound to see why it counted or not." }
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
        waitFor("night_origin")
        assertEquals("Judged by \"Classic\", only episodes recorded", text("night_origin"))
        openAnalysis()
        waitFor("night_not_heard")
        assertEquals("The AI has not heard this night. It could only judge it now if the whole night had been recorded.", text("night_not_heard"))
        assertFalse("There is nothing to compare", exists("finds_classic"))
        assertFalse("It was not recorded", exists("old_nights_button"))
        select(points(3).first { !it.isSnore })
        assertFalse(textsIn("selected_sound").any { "AI" in it })
        compose.onNodeWithTag("analysis_back_button").performScrollTo().performClick()
        compose.waitForIdle()
        val nights = model.history.value!!.nights
        assertEquals(listOf(true, false, true), nights.map { it.summary!!.isLeftToClassic })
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
        assertEquals("The AI has not heard this night yet. The whole night was recorded, so it can still check it.", text("night_not_heard"))
        screenshot("not-heard")
        compose.onNodeWithTag("old_nights_button").performScrollTo().performClick()
        compose.waitUntil(15_000) { text("night_not_heard") == "The AI will check this night when the phone is charging." }
        assertTrue(OldNightsJob.isPlanned(app))
        // What the job does when the phone is charging
        AppTestData.hear(3) { Hearing(88) }
        waitFor("finds_trained_ear")
        assertFalse(exists("night_not_heard"))
    }

    @Test
    fun theSettingsSayHowWellTheAiKnowsTheNights() {
        FakeNetwork.install(app)
        launch(Listener.TOGETHER)
        // One of the nights was recorded as a whole
        val session = runBlocking { db.sessionDao().getSession(1)!! }
        PcmFile(SessionRecordingStore.newRecording(SessionRecordingStore.directory(app), session.startTime), "${session.startTime}-${session.endTime - session.startTime}").write(ShortArray(1600))
        openDetection()
        waitFor("nights_so_far")
        assertEquals(
            listOf(
                "Your nights so far", "The AI has heard", "0", "It can still check", "1", "Stay with Classic", "2", "Check older nights",
                "8 h were recorded of them. Depending on the phone, the AI often needs 10 to 60 minutes for a night, and the phone has to be charging. Please be patient. " +
                    "The AI can only judge a night afterwards if the whole night was recorded."
            ),
            textsIn("nights_so_far")
        )
        compose.onNodeWithTag("about_model_button").performScrollTo().performClick()
        waitFor("about_model_dialog")
        val texts = textsIn("about_model_dialog")
        assertTrue("$texts", listOf("Storage", "4.1 MB", "about 25 MB", "about 1 min", "under 1%").all { it in texts })
        screenshot("about")
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithTag("old_nights_button").performScrollTo().performClick()
        waitFor("old_nights_progress")
        assertEquals("The AI checks the older nights when the phone is charging.", text("old_nights_progress"))
        assertTrue(OldNightsJob.isPlanned(app))
        // The dashboard says the same, also while it goes on
        compose.onNodeWithTag(AppTab.DASHBOARD.testTag).performClick()
        waitFor("old_nights_line")
        val progress = ReflectionHelpers.getStaticField<MutableStateFlow<OldNightsProgress?>>(OldNightsJob::class.java, "_progress")
        fun line() = textsIn("old_nights_line").joinToString().replace(Regex("[\\u202f\\u00a0]"), " ")
        assertEquals("The AI checks the older nights when the phone is charging.", line())
        progress.value = OldNightsProgress(nights = 1, percent = 34, minutesLeft = null)
        compose.waitForIdle()
        assertEquals("The AI is checking older nights: 34% done.", line())
        progress.value = OldNightsProgress(nights = 1, percent = 41, minutesLeft = 131)
        compose.waitForIdle()
        assertEquals("Nobody knows it to the minute", "The AI is checking older nights: 41% done, about 2 h 15 min left.", line())
        screenshot("old-nights")
        AppTestData.pretendMonitoring(true)
        waitFor("live_chart")
        assertTrue("Also while a night is measured", exists("old_nights_line") || runCatching { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("old_nights_line")) }.isSuccess)
        AppTestData.pretendMonitoring(false)
        progress.value = null
        openDetection()
        waitFor("old_nights_stop")
        compose.onNodeWithTag("old_nights_stop").performScrollTo().performClick()
        waitFor("old_nights_button")
        assertFalse(OldNightsJob.isPlanned(app))
        compose.onNodeWithTag(AppTab.DASHBOARD.testTag).performClick()
        waitFor("dashboard_start_button")
        assertFalse(exists("old_nights_line"))
    }

    private val evening = RecordedNight.START
    private val day = 24 * 3_600_000L

    /** Nights that were recorded in every way there is, before the AI came: as a whole, not at all, only episodes, and one after a short test. */
    private fun recordNights() {
        // Instead of the usual ones
        AppTestData.resetDatabase()
        app.deleteDatabase(db.openHelper.databaseName)
        AppTestData.resetDatabase()
        SessionRecordingStore.directory(app).deleteRecursively()
        RecordedNight.save(evening)
        RecordedNight.save(evening + day, parts = emptyList())
        RecordedNight.save(evening + 2 * day, RecordedNight.episodes, isWhole = false)
        RecordedNight.save(evening + 3 * day, parts = emptyList())
        RecordedNight.save(evening + 3 * day + 20 * 60_000)
        FakeNetwork.install(app)
    }

    private fun message(): String = textsIn("applied_settings").first { "judge" in it }
    private fun nightsSoFar(): List<String> = textsIn("nights_so_far").filter { it.toIntOrNull() != null }

    /** What the header of a night says about its origin, and about the AI. */
    private fun origin(start: Long): List<String> {
        scrollTo("night_$start")
        val texts = textsIn("night_$start")
        return texts.drop(texts.indexOfFirst { it.startsWith("Judged by") }.also { assertTrue("$texts", it > 0) }).filter { "AI" in it || "record" in it }
    }

    /** Whoever chooses the AI expects it to judge all nights. So the app does whatever it can, and says what it can't. */
    @Test
    fun applyingTheAiSaysWhoJudgesWhichNight() {
        recordNights()
        launch()
        val before = model.history.value!!.nights.map { it.snoringSeconds }
        openDetection()
        waitFor("nights_so_far")
        press("listener_together")
        apply()
        assertEquals("\"Classic with AI\" judges every new night. The AI will check 2 older nights while the phone is charging. Classic judges the rest.", message())
        assertTrue("Nobody has to look for a button", OldNightsJob.isPlanned(app))
        assertEquals(listOf("0", "2", "2"), nightsSoFar())
        assertEquals("The AI checks the older nights when the phone is charging.", text("old_nights_progress"))
        press(AppTab.HISTORY.testTag)
        val waits = "The AI will check this night when the phone is charging."
        compose.waitUntil(15_000) { waits in origin(evening + 3 * day) }
        assertEquals("Judged by \"Classic\", partly recorded", origin(evening + 3 * day).first())

        // The phone is charging
        runBlocking { OldNightsJob.listenToAll(app) }
        // Android forgets a job that is done
        OldNightsJob.stop(app)
        compose.waitUntil(15_000) { "Judged by \"Classic with AI\", whole night recorded" in origin(evening) }
        assertEquals(listOf("Judged by \"Classic\", no recording"), origin(evening + day))
        assertEquals(listOf("Judged by \"Classic\", only episodes recorded"), origin(evening + 2 * day))
        // The newest one is open, and lists its sessions, also with the newest first
        val times = "\\d+:\\d\\d [AP]M – \\d+:\\d\\d [AP]M"
        val mixed = origin(evening + 3 * day)
        assertEquals("Judged by \"Classic with AI\" and \"Classic\", partly recorded", mixed.first())
        assertTrue("$mixed", mixed.size == 3 && Regex("$times: \"Classic with AI\", everything recorded").matches(mixed[1]) && Regex("$times: \"Classic\", no recording").matches(mixed[2]))
        scrollTo("night_${evening + 2 * day}")
        press("toggle_night_${evening + 2 * day}")
        compose.waitUntil(15_000) { origin(evening + 2 * day).last() == "The AI has not heard this night. It could only judge it now if the whole night had been recorded." }
        val after = model.history.value!!.nights.map { it.snoringSeconds }
        assertEquals("Only the nights that it has heard have changed", listOf(true, false, false, true), before.zip(after) { a, b -> a != b })
        screenshot("history")

        // The settings know it as well
        openDetection()
        waitFor("nights_so_far")
        compose.waitUntil(15_000) { nightsSoFar() == listOf("2", "0", "2") }
        assertFalse(exists("old_nights_button"))
        assertEquals("The AI can only judge a night afterwards if the whole night was recorded.", textsIn("nights_so_far").last())
        chooseAiAlone()
        apply()
        assertEquals("\"AI\" judges 2 of 4 nights now. Classic judges the other 2, because the AI has not heard them.", message())
        assertFalse(OldNightsJob.isPlanned(app))
    }

    /** One session that the AI has not heard must not hide what it says about the others. */
    @Test
    fun aNightThatTheAiHasHeardInPartCanBeCompared() {
        recordNights()
        runBlocking { OldNightsJob.listenToAll(app) }
        launch(Listener.TOGETHER)
        openAnalysis()
        waitFor("finds_trained_ear")
        assertEquals("The AI has not heard all of this night. Classic judges the rest, whoever you choose.", text("night_partly_heard"))
        assertFalse(exists("night_not_heard"))
        screenshot("partly-heard")
        select(points(4).first { it.isSnore })
        assertTrue(textsIn("selected_sound").toString(), textsIn("selected_sound").any { "Judged by Classic, because the AI has not heard it." in it })
        select(points(5).first { it.loudness > 10 })
        assertTrue(textsIn("selected_sound").toString(), textsIn("selected_sound").any { "AI" in it && "Classic" in it && "Judged" !in it })
    }

    @Test
    fun undoStopsWhatApplyHasStarted() {
        recordNights()
        launch()
        openDetection()
        press("listener_together")
        apply()
        assertTrue(OldNightsJob.isPlanned(app))
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(15_000) { !OldNightsJob.isPlanned(app) }
        assertEquals(Listener.CLASSIC, DetectionSettings.load(prefs).listener)

        // What the user has started stays, and so does what the user has stopped
        compose.onNodeWithTag("old_nights_button").performScrollTo().performClick()
        press("listener_together")
        apply()
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(15_000) { model.detection.value.listener == Listener.CLASSIC }
        compose.waitForIdle()
        assertTrue(OldNightsJob.isPlanned(app))
        press("listener_together")
        apply()
        // The message covers the button for a moment
        compose.mainClock.advanceTimeBy(15_000)
        compose.waitUntil(15_000) { model.applied.value == null }
        compose.onNodeWithTag("old_nights_stop").performScrollTo().performClick()
        waitFor("old_nights_button")
        scrollTo("preset_picker")
        press("preset_SENSITIVE")
        apply()
        assertFalse("Another limit is no reason to start again", OldNightsJob.isPlanned(app))
        assertEquals("\"Classic with AI\" judges every new night. Classic still judges your 4 older nights, because the AI has not heard them.", message())
    }

    /** For example with the settings from another phone. */
    @Test
    fun aModelThatWasMissingListensToTheOlderNightsAtOnce() {
        recordNights()
        EarModel(app).remove()
        launch(Listener.TOGETHER)
        openDetection()
        press("get_model_button")
        waitFor("get_model_dialog")
        compose.waitUntil(15_000) { "It can also judge 2 of your 4 older nights, because they were recorded as a whole." in text("what_ai_will_hear") }
        assertFalse(OldNightsJob.isPlanned(app))
        FakeNetwork.offer(app)
        model.ear.install(FakeNetwork.CHOSEN)
        waitUntilGone("get_model_dialog")
        assertTrue(OldNightsJob.isPlanned(app))
    }

    /** The AI is only named while it really listens. */
    @Test
    fun theDashboardSaysWhoIsListening() {
        FakeNetwork.install(app)
        launch(Listener.TOGETHER)
        fun say(ai: AiInSession) {
            ReflectionHelpers.getStaticField<MutableStateFlow<AiInSession>>(SnoreDetectionService::class.java, "_aiInSession").value = ai
            compose.waitForIdle()
        }
        AppTestData.pretendMonitoring(true)
        try {
            say(AiInSession.LISTENING)
            assertEquals("Classic and the AI are listening", text("who_listens"))
            assertFalse(exists("ai_not_listening"))
            say(AiInSession.ABSENT)
            assertEquals("It came after this session had begun", "Classic is listening", text("who_listens"))
            assertFalse(exists("ai_not_listening"))
            say(AiInSession.FAILED)
            assertEquals("Classic is listening", text("who_listens"))
            assertEquals("The AI stopped working. Since then, Classic has judged alone.", text("ai_not_listening"))
            model.ear.remove()
            compose.waitForIdle()
            assertEquals("The AI model is missing on this phone. Until it is there, Classic judges alone.", text("ai_not_listening"))
        } finally {
            say(AiInSession.ABSENT)
            AppTestData.pretendMonitoring(false)
        }
    }

    @Test
    fun whatIsFoldedSaysWhetherItIsAsUsual() {
        launch()
        openDetection()
        scrollTo("fine_tuning")
        compose.onNodeWithTag("fine_tuning").assertTextContains("Nothing changed")
        scrollTo("preset_picker")
        press("preset_SENSITIVE")
        compose.onNodeWithTag("fine_tuning").assertTextContains("Nothing changed")
        scrollTo("criterion_loudness")
        compose.onNodeWithTag("criterion_loudness_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        scrollTo("fine_tuning")
        compose.onNodeWithTag("fine_tuning").assertTextContains("Your own values")
        press("fine_tuning")
        for (tag in listOf("criterion_loudness", "ai_alone_card", "episode_end")) assertFalse(tag, exists(tag))
        assertTrue("What is tried stays tried", exists("tried_settings"))
        assertFalse("It stays closed", Details.FINE_TUNING.isOpen(prefs))
        press("reset_tried_button")
        press("fine_tuning")
        assertTrue(Details.FINE_TUNING.isOpen(prefs))
    }

    /** Without the AI, everybody knows who judged. */
    @Test
    fun withoutTheAiANightOnlySaysWhatWasRecorded() {
        launch()
        press(AppTab.HISTORY.testTag)
        waitFor("night_origin")
        assertEquals("Only episodes recorded", text("night_origin"))
        press(AppTab.DASHBOARD.testTag)
        assertFalse("The dashboard only says what is unusual", exists("night_origin"))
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
        assertFalse("This night was heard", exists("night_origin"))
    }
}
