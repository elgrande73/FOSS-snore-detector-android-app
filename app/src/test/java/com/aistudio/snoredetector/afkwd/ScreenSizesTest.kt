package com.aistudio.snoredetector.afkwd

import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.Hyphens
import androidx.test.core.app.ActivityScenario
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.HistoryView
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.ui.GUIDE
import com.aistudio.snoredetector.afkwd.viewmodel.EarController
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Opens the real app on the screens it has to support, from normal to the largest font size, and
 * checks every text on every screen: nothing cut off, and no word broken in the middle.
 *
 * The windows are as wide as the phones but very tall, so that a whole screen is laid out at once.
 * Set the SCREENSHOTS environment variable to a folder to also save an image of each screen, and
 * ALL_SCREENS to anything for every width with every font size, as before a release. That takes minutes.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenSizesTest(private val name: String, private val widthDp: Int, private val fontScale: Float, private val language: String) {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>
    private val problems = mutableListOf<String>()
    private val usualLocale = Locale.getDefault()

    @Before
    fun openApp() {
        Locale.setDefault(Locale.forLanguageTag(language.replace("-r", "-")))
        RuntimeEnvironment.setQualifiers("$language-w${widthDp}dp-h${HEIGHT_DP}dp-port-notnight-mdpi")
        RuntimeEnvironment.setFontScale(fontScale)
        AppTestData.resetDatabase()
        AppTestData.grantPermissions()
        AppTestData.seed(view = HistoryView.CHART)
        // The first minutes of the last night were recorded, so that time without snoring can be selected
        val start = 1_790_000_000_000L - 86_400_000L
        val recordings = SessionRecordingStore.directory(RuntimeEnvironment.getApplication())
        PcmFile(SessionRecordingStore.newRecording(recordings, start), "$start-1200000").write(ShortArray(1600))
        // The AI has heard the last night, and is gone now. The first night was recorded as a whole, so it can still listen to that
        FakeNetwork.prepare()
        AppTestData.hear(3) { if (it.likeness >= 55) Hearing(88) else Hearing(12, SoundWord.COUGHING) }
        val first = start - 2 * 86_400_000L
        PcmFile(SessionRecordingStore.newRecording(recordings, first), "$first-28800000").write(ShortArray(1600))
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun closeApp() {
        AppTestData.pretendMonitoring(false)
        scenario.close()
        FakeNetwork.forget(RuntimeEnvironment.getApplication())
        AppTestData.resetDatabase()
        RuntimeEnvironment.setFontScale(1f)
        Locale.setDefault(usualLocale)
    }

    @Test
    fun everyTextFitsOnEveryScreen() {
        waitFor("night_chart")
        check("dashboard")
        compose.onNodeWithTag("mark_part_button").performClick()
        check("dashboard marking")
        compose.onNodeWithTag("stop_marking_button").performClick()
        AppTestData.pretendMonitoring(true)
        waitFor("live_chart")
        check("dashboard running")
        for (reason in listOf(Gap.MEDIA, Gap.CALL)) {
            AppTestData.pretendPause(reason)
            waitFor("pause_card")
            check("dashboard paused for $reason")
        }
        AppTestData.pretendMonitoring(false)

        open(AppTab.HISTORY)
        waitFor("night_charts")
        check("history charts")
        compose.onNodeWithTag("view_list").performClick()
        waitFor("autoplay_button")
        check("history")
        compose.onAllNodes(hasContentDescription(text(R.string.show_details)))[0].performClick()
        check("history details")
        compose.onNodeWithTag("history_menu_button").performClick()
        compose.onNodeWithTag("multi_select_toggle_button").performClick()
        compose.onNodeWithTag("select_all_button").performClick()
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.selected_count, 52)).assertExists()
        check("history selecting")
        compose.onNodeWithTag("delete_selected_button").performClick()
        check("delete dialog")
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        compose.onNodeWithTag("exit_selection_button").performClick()
        compose.onAllNodes(hasText(text(R.string.analysis)))[0].performClick()
        waitFor("chart_loudness")
        check("analysis")
        compose.onNodeWithTag("chart_likeness").performTouchInput { click(center) }
        compose.onNodeWithTag("zoom_10").performClick()
        check("analysis details")
        // With the longest text there is
        compose.onNodeWithTag("preset_SENSITIVE").performClick()
        check("analysis trying")
        compose.onNodeWithTag("analysis_back_button").performClick()
        compose.onNodeWithTag("history_menu_button").performClick()
        compose.onNodeWithTag("export_csv_button").performClick()
        check("export dialog")
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        compose.onNodeWithTag("filter_errors_tab").performClick()
        check("problems")
        compose.onAllNodes(hasContentDescription(text(R.string.show_details)))[0].performClick()
        check("problem details")

        open(AppTab.STATISTICS)
        waitFor("edit_tags_button")
        check("statistics")
        // The tag dialog is left out: under Robolectric, any dialog with a text field never comes to rest

        // Still with the settings that are tried in the analysis
        open(AppTab.SETTINGS)
        waitFor("tried_settings")
        check("settings")
        compose.onNodeWithTag("apply_tried_button").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text(R.string.undo))).fetchSemanticsNodes().isNotEmpty() }
        check("settings applied")
        toggleSection("detection")
        listOf("loudness", "likeness", "repetition").forEach {
            compose.onNodeWithTag("criterion_${it}_info").performClick()
        }
        check("detection settings")
        choosesTheAi()
        toggleSection("detection")
        for (section in listOf("microphone", "night", "recordings", "backup")) {
            toggleSection(section)
            check("settings $section")
            toggleSection(section)
        }
        toggleSection("app")
        check("settings app")
        compose.onNodeWithTag("show_shortcuts_button").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
        check("shortcut list")
        compose.onNodeWithText(text(R.string.close)).performClick()
        compose.onNodeWithTag("change_shortcut_button").performClick()
        check("shortcut recorder")
        compose.onNodeWithText(text(R.string.cancel)).performClick()

        open(AppTab.GUIDE)
        for (index in GUIDE.indices) {
            if (index > 0) compose.onNodeWithTag("guide_section_${index}_toggle").performClick() // the first is open already
            check("guide ${index + 1}")
            compose.onNodeWithTag("guide_section_${index}_toggle").performClick() // a fully opened guide is taller than the window
        }

        assertTrue(problems.joinToString("\n", prefix = "$name, font ${fontScale}x:\n"), problems.isEmpty())
    }

    /** From the choice of who listens over the download to the hints about nights that the AI has not heard. */
    private fun choosesTheAi() {
        lateinit var ear: EarController
        scenario.onActivity { ear = it.viewModels<SnoreViewModel>().value.ear }
        val app = RuntimeEnvironment.getApplication()
        compose.onNodeWithTag("listener_together").performClick()
        waitFor("get_model_dialog")
        FakeNetwork.offer(app, "something else".byteInputStream())
        ear.install(FakeNetwork.CHOSEN)
        waitFor("model_problem")
        check("get model")
        FakeNetwork.offer(app)
        ear.install(FakeNetwork.CHOSEN)
        waitFor("about_model_button")
        waitFor("tried_settings")
        check("ai chosen")
        compose.onNodeWithTag("apply_tried_button").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text(R.string.undo))).fetchSemanticsNodes().isNotEmpty() }
        waitFor("old_nights_progress")
        check("ai applied")
        compose.onNodeWithTag("old_nights_stop").performClick()
        waitFor("old_nights_button")
        check("ai stopped")
        compose.onNodeWithTag("about_model_button").performClick()
        waitFor("about_model_dialog")
        check("about model")
        compose.onNodeWithText(text(R.string.close)).performClick()
        // The night that the AI can't hear any more, and the one that it still can
        open(AppTab.HISTORY)
        compose.onNodeWithTag("view_chart").performClick()
        for (days in 2L..3L) compose.onNodeWithTag("toggle_night_${1_790_000_000_000L - days * 86_400_000L}").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("night_not_heard"), useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
        check("history with the ai")
        for (days in 2L..3L) compose.onNodeWithTag("toggle_night_${1_790_000_000_000L - days * 86_400_000L}").performClick()
        open(AppTab.STATISTICS)
        waitFor("judged_by_classic")
        check("statistics with a hint")
        ear.remove()
        open(AppTab.DASHBOARD)
        waitFor("model_missing_card")
        check("dashboard without the model")
        open(AppTab.SETTINGS)
        waitFor("section_detection")
    }

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun toggleSection(name: String) = compose.onNodeWithTag("section_$name").performClick()

    private fun open(tab: AppTab) = compose.onNodeWithTag(tab.testTag).performClick()

    private fun waitFor(tag: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun check(screen: String) {
        compose.waitForIdle()
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        roots.last().allTexts().forEach { (text, layout) ->
            // The layout rounds to whole pixels, so its own overflow flags are too strict
            val widest = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
            val isOneLine = !layout.layoutInput.softWrap
            if (widest > layout.size.width + 1 ||
                (isOneLine && layout.multiParagraph.maxIntrinsicWidth > layout.size.width + 1) || layout.multiParagraph.didExceedMaxLines ||
                layout.multiParagraph.height > layout.size.height + 1) {
                problems += "$screen: cut off: \"${text.take(60)}\" (${layout.size.width} wide, needs ${maxOf(widest, layout.multiParagraph.maxIntrinsicWidth)}; ${layout.multiParagraph.height} high, has ${layout.size.height})"
            }
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                val string = layout.layoutInput.text.text
                // Technical names such as MONITORING_INTERRUPTED can be wider than a small screen by themselves
                val word = string.take(end).takeLastWhile { !it.isWhitespace() } + string.drop(end).takeWhile { !it.isWhitespace() }
                if (word.length >= 20) continue
                // Long German words can be wider than a line. Then they need a hyphen
                if (!language.startsWith("en") && layout.layoutInput.style.hyphens == Hyphens.Auto) continue
                if (string[end - 1].isLetterOrDigit() && string.getOrNull(end)?.isLetterOrDigit() == true) {
                    problems += "$screen: word broken after \"${string.take(end).takeLast(12)}\" in \"${text.take(60)}\" (${layout.size.width} wide)"
                }
            }
        }
        System.getenv("SCREENSHOTS")?.let { folder ->
            val file = "$folder/${if (language.startsWith("en")) "" else language.take(2) + "-"}${widthDp}dp-${fontScale}x-${screen.replace(' ', '_')}.png"
            val hasDialog = compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
            (if (hasDialog) compose.onNode(isDialog()) else compose.onNode(isRoot())).captureRoboImage(file)
        }
    }

    private fun SemanticsNode.allTexts(): List<Pair<String, TextLayoutResult>> = buildList {
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { read ->
            val layouts = mutableListOf<TextLayoutResult>()
            if (read(layouts)) layouts.forEach { add(it.layoutInput.text.text to it) }
        }
        children.forEach { addAll(it.allTexts()) }
    }

    companion object {
        private const val HEIGHT_DP = 12000

        private const val ENGLISH = "en-rUS"
        private const val GERMAN = "de-rDE"

        private val WIDTHS = mapOf(
            320 to "Small phone or enlarged display",
            360 to "Motorola 720p and 1080p",
            406 to "Motorola 1220p",
            414 to "Fairphone 6",
            448 to "Large phone",
            600 to "Tablet or unfolded",
            800 to "Phone in landscape"
        )

        /** The narrowest and the widest, every font size, and both languages: German words are long. */
        private val USUAL = listOf(
            Triple(320, 1.3f, ENGLISH), Triple(360, 2.0f, ENGLISH), Triple(800, 1.0f, ENGLISH),
            Triple(320, 2.0f, GERMAN), Triple(414, 1.0f, GERMAN), Triple(600, 1.3f, GERMAN)
        )
        private val ALL = WIDTHS.keys.flatMap { width -> listOf(1.0f, 1.3f, 2.0f).map { Triple(width, it, ENGLISH) } + listOf(1.0f, 2.0f).map { Triple(width, it, GERMAN) } }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}, {2}x, {3}")
        fun data(): List<Array<Any>> =
            (if (System.getenv("ALL_SCREENS") == null) USUAL else ALL).map { (width, font, language) -> arrayOf(WIDTHS.getValue(width), width, font, language) }
    }
}
