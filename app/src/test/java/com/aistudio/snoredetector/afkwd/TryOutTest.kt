package com.aistudio.snoredetector.afkwd

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun openTheTimeline() {
        RuntimeEnvironment.setQualifiers(size)
        RuntimeEnvironment.setFontScale(fontScale)
        AppTestData.resetDatabase()
        AppTestData.grantPermissions()
        AppTestData.preferList()
        val session = AppTestData.seedLongNight(System.currentTimeMillis() - 14 * 3_600_000L).last()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("open_timeline_$session")
        compose.onNodeWithTag("open_timeline_$session").performScrollTo().performClick()
        waitFor("play_track")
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
    private fun result() = compose.onNodeWithTag("try_settings_result").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/try-${phone.replace(' ', '_')}-$name.png") }
    }

    @Test
    fun everySliderIsRightBelowItsChart() {
        compose.onNodeWithTag("chart_loudness").performTouchInput { click(Offset(width * 0.4f, centerY)) }
        compose.waitForIdle()
        assertTrue(exists("selected_sound_card"))
        screenshot("before")

        compose.onNodeWithTag("try_settings_button").performScrollTo().performClick()
        compose.waitForIdle()
        screenshot("open")
        assertFalse("The sliders take the place of the values", exists("selected_sound_card"))
        val bottom = if (exists("app_bottom_bar")) bounds("app_bottom_bar").start else compose.onAllNodes(isRoot())[0].fetchSemanticsNode().size.height.toFloat()
        if (fitsAsAWhole) {
            assertTrue("The first chart begins at ${bounds("chart_loudness")}", bounds("chart_loudness").start >= 0f)
            assertTrue("The result ends at ${bounds("use_tried_settings_button")} of $bottom", bounds("use_tried_settings_button").endInclusive <= bottom)
        }
        for (name in listOf("loudness", "likeness", "repetition")) {
            val slider = compose.onNodeWithTag("try_$name").performScrollTo()
            compose.waitForIdle()
            val chart = bounds("chart_$name")
            assertTrue("$name: the chart is at $chart, the slider at ${bounds("try_$name")} of 0..$bottom", chart.start >= 0f && bounds("try_$name").endInclusive <= bottom)
            val before = result()
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(if (name == "loudness") 15f else if (name == "likeness") 80f else 6f) }
            compose.waitForIdle()
            assertNotEquals("$name changes what is found", before, result())
            assertEquals("Nothing moves away", chart, bounds("chart_$name"))
        }
        compose.onNodeWithTag("preset_LOUD_ONLY").performScrollTo().performClick()
        compose.waitForIdle()
        screenshot("loud-only")

        compose.onNodeWithTag("close_try_button").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue("The values are back", exists("selected_sound_card"))
        assertTrue(bounds("selected_sound_card").start < bounds("try_settings_card").start)
        assertEquals("As high as before", 96f, compose.onNodeWithTag("chart_loudness").fetchSemanticsNode().size.height / RuntimeEnvironment.getApplication().resources.displayMetrics.density, 1f)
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
