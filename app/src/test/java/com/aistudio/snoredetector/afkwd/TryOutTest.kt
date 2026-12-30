package com.aistudio.snoredetector.afkwd

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Whoever moves a slider wants to see what it does, on any screen and without scrolling. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class TryOutTest(private val phone: String, private val size: String, private val fontScale: Float, private val fitsAsAWhole: Boolean) {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun openTheAnalysis() {
        RuntimeEnvironment.setQualifiers(size)
        RuntimeEnvironment.setFontScale(fontScale)
        AppTestData.resetDatabase()
        AppTestData.grantPermissions()
        AppTestData.seedLongNight(System.currentTimeMillis() - 14 * 3_600_000L)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        // On a low screen, the night is further down
        compose.waitUntil(15_000) {
            if (!exists("try_settings_button")) runCatching { compose.onNodeWithTag("dashboard").performScrollToNode(hasTestTag("last_night_card")) }
            exists("try_settings_button")
        }
        compose.onNodeWithTag("try_settings_button").performScrollTo().performClick()
        waitFor("selected_sound")
    }

    @After
    fun close() {
        scenario.close()
        SessionRecordingStore.deleteAll(SessionRecordingStore.directory(RuntimeEnvironment.getApplication()))
        AppTestData.resetDatabase()
        RuntimeEnvironment.setFontScale(1f)
    }

    private fun waitFor(tag: String) = compose.waitUntil(15_000) { exists(tag) }
    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().let { node -> node.positionInRoot.y..node.positionInRoot.y + node.size.height }
    private fun result() = compose.onNodeWithTag("found_text").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/try-${phone.replace(' ', '_')}-$name.png") }
    }

    @Test
    fun everySliderIsRightBelowItsChart() {
        screenshot("open")
        val bottom = if (exists("app_bottom_bar")) bounds("app_bottom_bar").start else compose.onAllNodes(isRoot())[0].fetchSemanticsNode().size.height.toFloat()
        for (name in listOf("loudness", "likeness", "repetition")) {
            val slider = compose.onNodeWithTag("try_$name").performScrollTo()
            compose.waitForIdle()
            val chart = bounds("chart_$name")
            // From the first change on, there is a bar with the result
            val end = if (exists("tried_settings")) bounds("tried_settings").start else bottom
            assertTrue("$name: the chart is at $chart, the slider at ${bounds("try_$name")} of 0..$end", chart.start >= 0f && bounds("try_$name").endInclusive <= end)
            val before = result()
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(if (name == "loudness") 15f else if (name == "likeness") 80f else 6f) }
            compose.waitForIdle()
            assertNotEquals("$name changes what is found", before, result())
            assertEquals("Nothing moves away", chart, bounds("chart_$name"))
        }
        compose.onNodeWithTag("preset_LOUD_ONLY").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("apply_tried_button").assertIsDisplayed()
        screenshot("loud-only")
        if (fitsAsAWhole) assertTrue("With the result, the first chart is still there: ${bounds("chart_loudness")}", bounds("chart_loudness").start >= 0f)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun phones(): List<Array<Any>> = listOf<Array<Any>>(
            // The most common sizes, without the 52 dp that the bars of Android take. In German, because its words are longer
            arrayOf("Samsung Galaxy A", "de-rDE-w360dp-h748dp-420dpi", 1f, true),
            arrayOf("Google Pixel", "de-rDE-w393dp-h799dp-420dpi", 1f, true),
            arrayOf("Motorola Edge", "de-rDE-w406dp-h852dp-420dpi", 1f, true),
            arrayOf("Fairphone 6", "de-rDE-w414dp-h870dp-420dpi", 1f, true),
            arrayOf("English", "en-rUS-w360dp-h748dp-420dpi", 1f, true),
            arrayOf("Large font", "de-rDE-w360dp-h748dp-420dpi", 1.5f, false),
            arrayOf("Small phone", "de-rDE-w320dp-h516dp-420dpi", 1f, false),
            arrayOf("Landscape", "de-rDE-w800dp-h336dp-420dpi", 1f, false)
        )
    }
}
