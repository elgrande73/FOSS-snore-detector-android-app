package com.aistudio.snoredetector.afkwd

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
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.ui.GUIDE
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
 * Set the SCREENSHOTS environment variable to a folder to also save an image of each screen.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
abstract class ScreenSizesTest(private val name: String, private val widthDp: Int, private val fontScale: Float, private val language: String = "en-rUS") {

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
        AppTestData.seed()
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun closeApp() {
        AppTestData.pretendMonitoring(false)
        scenario.close()
        AppTestData.resetDatabase()
        RuntimeEnvironment.setFontScale(1f)
        Locale.setDefault(usualLocale)
    }

    @Test
    fun everyTextFitsOnEveryScreen() {
        check("dashboard")
        AppTestData.pretendMonitoring(true)
        waitFor("live_chart")
        check("dashboard running")
        AppTestData.pretendMonitoring(false)

        open(AppTab.HISTORY)
        waitFor("autoplay_button")
        check("history")
        compose.onAllNodes(hasContentDescription(text(R.string.show_details)))[0].performClick()
        check("history details")
        compose.onAllNodes(hasText(text(R.string.timeline)))[0].performClick()
        waitFor("chart_loudness")
        check("timeline")
        compose.onNodeWithTag("chart_likeness").performTouchInput { click(center) }
        compose.onNodeWithTag("try_settings_button").performClick()
        repeat(4) { compose.onNodeWithTag("zoom_in_button").performClick() }
        check("timeline details")
        compose.onNodeWithTag("timeline_back_button").performClick()
        compose.onNodeWithTag("export_csv_button").performClick()
        check("export dialog")
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        compose.onNodeWithTag("filter_near_misses_tab").performClick()
        waitFor("apply_suggestion_button")
        check("near misses")
        compose.onNodeWithTag("filter_errors_tab").performClick()
        check("problems")
        compose.onAllNodes(hasContentDescription(text(R.string.show_details)))[0].performClick()
        check("problem details")

        open(AppTab.STATISTICS)
        waitFor("edit_tags_button")
        check("statistics")
        // The tag dialog is left out: under Robolectric, any dialog with a text field never comes to rest

        open(AppTab.SETTINGS)
        check("settings")
        toggleSection("detection")
        listOf("loudness", "likeness", "repetition").forEach {
            compose.onNodeWithTag("criterion_${it}_info").performClick()
        }
        check("detection settings")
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
                (isOneLine && layout.multiParagraph.maxIntrinsicWidth > layout.size.width + 1) ||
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

        fun screens(): List<Array<Any>> = listOf(
            "Small phone or enlarged display" to 320,
            "Motorola 720p and 1080p" to 360,
            "Motorola 1220p" to 406,
            "Fairphone 6" to 414,
            "Large phone" to 448,
            "Tablet or unfolded" to 600,
            "Phone in landscape" to 800
        ).map { (name, width) -> arrayOf(name, width) }
    }
}

// One class per font size, so that they can run side by side

@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenSizesNormalFontTest(name: String, widthDp: Int) : ScreenSizesTest(name, widthDp, 1.0f) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun data() = screens()
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenSizesLargeFontTest(name: String, widthDp: Int) : ScreenSizesTest(name, widthDp, 1.3f) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun data() = screens()
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenSizesLargestFontTest(name: String, widthDp: Int) : ScreenSizesTest(name, widthDp, 2.0f) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun data() = screens()
    }
}

// German words are long. The widths in between are covered by the tests above

@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenSizesGermanTest(name: String, widthDp: Int, fontScale: Float) : ScreenSizesTest(name, widthDp, fontScale, "de-rDE") {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}, {2}")
        fun data() = screens().flatMap { (name, width) -> listOf(1.0f, 2.0f).map { arrayOf(name, width, it) } }
    }
}
