package com.aistudio.snoredetector.afkwd

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.viewModels
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer

/** Twelve hours in two sessions, all of it recorded: everything has to be in reach, and one night. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h922dp-420dpi")
class LongNightTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val recordings = SessionRecordingStore.directory(app)
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var sessions: List<Long>

    /** Last night, 21:30. */
    private val start = Calendar.getInstance().apply {
        timeInMillis = NightStats.epochDayToUtcMillis(NightStats.nightEpochDay(System.currentTimeMillis() - 12 * HOUR))
        val day = Triple(get(Calendar.YEAR), get(Calendar.MONTH), get(Calendar.DAY_OF_MONTH))
        clear()
        set(day.first, day.second, day.third, 21, 30)
    }.timeInMillis
    private val end = start + 12 * HOUR

    @Before
    fun launch() {
        AppTestData.resetDatabase()
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.grantPermissions()
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000_000_000, 0) }
        AppTestData.preferList()
        sessions = AppTestData.seedLongNight(start)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("night_chart")
    }

    @After
    fun close() {
        scenario.close()
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.resetDatabase()
    }

    private fun waitFor(tag: String) = compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario.onActivity { model = it.viewModels<SnoreViewModel>().value }
            return model
        }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun text(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun openAnalysis() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("open_analysis_${sessions[1]}")
        tap("open_analysis_${sessions[1]}")
        waitFor("selected_sound")
    }

    /** How much the charts show, as the title says it. */
    private val shownMillis: Long
        get() {
            val times = text("shown_times").withPlainSpaces().substringAfterLast(", ").split(" – ")
            val format = SimpleDateFormat(if (times[0].count { it == ':' } == 2) "h:mm:ss a" else "h:mm a", Locale.US)
            val (from, until) = times.map { format.parse(it)!!.time }
            return if (until > from) until - from else until - from + 24 * HOUR
        }

    /** The moment in the middle of the charts, from the overview. */
    private val middle get() = start + compose.onNodeWithTag("night_overview").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toLong()

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/long-$name.png") }
    }

    @Test
    fun theLastNightHasBothSessions() {
        screenshot("dashboard")
        assertTrue(text("night_span"), text("night_span").endsWith(", 40 min switched off") && "9:30" in text("night_span"))
        val chart = compose.onNodeWithTag("night_chart").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive.toLong()
        assertEquals("From the start of the first one to the end of the last one", end - start, chart)
        openAnalysis()
        assertEquals(end - start, shownMillis)
        screenshot("timeline")
    }

    @Test
    fun everyPlaceIsAFewTapsAway() {
        openAnalysis()
        compose.onNodeWithTag("zoom_all").assertIsSelected()
        // From the whole night, a tap on the small one leads to the hour there
        compose.onNodeWithTag("night_overview").performScrollTo().performTouchInput { click(Offset(width * 0.5f, centerY)) }
        compose.waitForIdle()
        assertEquals(start + 6 * HOUR, middle, 5 * MINUTE)
        assertEquals(HOUR, shownMillis)
        compose.onNodeWithTag("zoom_60").assertIsSelected()
        screenshot("zoom-hour")
        // The overview leads anywhere
        for (hour in listOf(2, 11, 7)) {
            compose.onNodeWithTag("night_overview").performScrollTo().performTouchInput { click(Offset(width * hour / 12f, centerY)) }
            compose.waitForIdle()
            assertEquals("${(middle - start) / MINUTE} min", start + hour * HOUR, middle, 20 * MINUTE)
        }
        tap("zoom_1")
        assertEquals(MINUTE, shownMillis)
        assertEquals("The middle stays", start + 7 * HOUR, middle, 20 * MINUTE)
        screenshot("zoom-minute")
        tap("zoom_all")
        assertEquals(12 * HOUR, shownMillis)
    }

    @Test
    fun aSecondTapLeadsCloserAtThatPlace() {
        openAnalysis()
        val chart = compose.onNodeWithTag("chart_loudness").performScrollTo()
        val expected = listOf(HOUR, 10 * MINUTE, MINUTE, MINUTE)
        for ((step, length) in expected.withIndex()) {
            chart.performTouchInput { doubleClick(Offset(INSET * width + (1 - INSET) * width * 0.5f, 5f)) }
            compose.waitForIdle()
            assertEquals("After double tap ${step + 1}", length, shownMillis)
            assertEquals(start + 6 * HOUR, middle, 12 * MINUTE)
        }
        assertTrue("The line went along", model.playPosition.value!! in middle - MINUTE..middle + MINUTE)
    }

    @Test
    fun aFingerMovesTheChartsAndTheyGlideOn() {
        openAnalysis()
        tap("zoom_60")
        compose.onNodeWithTag("night_overview").performSemanticsAction(SemanticsActions.SetProgress) { it(6f * HOUR) }
        compose.waitForIdle()
        assertEquals(start + 6 * HOUR, middle, 1_000)
        val chart = compose.onNodeWithTag("chart_likeness").performScrollTo()
        // Slowly: exactly as far as the finger
        chart.performTouchInput { swipe(Offset(width * 0.9f, centerY), Offset(width * 0.4f, centerY), durationMillis = 2_000) }
        compose.waitForIdle()
        assertEquals("Half the width of the chart is a bit more than half an hour", start + 6 * HOUR + 33 * MINUTE, middle, 5 * MINUTE)
        // Quickly: further than the finger went
        val before = middle
        chart.performTouchInput { swipe(Offset(width * 0.9f, centerY), Offset(width * 0.4f, centerY), durationMillis = 60) }
        compose.waitForIdle()
        assertTrue("It went on for ${(middle - before) / MINUTE} min", middle - before > 60 * MINUTE)
        // Not over the end
        repeat(12) { chart.performTouchInput { swipe(Offset(width * 0.9f, centerY), Offset(width * 0.2f, centerY), durationMillis = 50) } }
        compose.waitForIdle()
        assertEquals(end - HOUR / 2, middle, 1_000)
        assertEquals(HOUR, shownMillis)
    }

    @Test
    fun twoFingersZoomToWhatIsBetweenThem() {
        openAnalysis()
        val chart = compose.onNodeWithTag("chart_likeness").performScrollTo()
        chart.performTouchInput {
            pinch(Offset(width * 0.45f, centerY), Offset(width * 0.15f, centerY), Offset(width * 0.65f, centerY), Offset(width * 0.95f, centerY))
        }
        compose.waitForIdle()
        assertEquals("Four times closer", 3 * HOUR, shownMillis, 40 * MINUTE)
        assertEquals(start + 6 * HOUR + 10 * MINUTE, middle, 40 * MINUTE)
        // And back out again
        repeat(2) {
            chart.performTouchInput {
                pinch(Offset(width * 0.15f, centerY), Offset(width * 0.45f, centerY), Offset(width * 0.95f, centerY), Offset(width * 0.65f, centerY))
            }
        }
        compose.waitForIdle()
        assertEquals(12 * HOUR, shownMillis)
        compose.onNodeWithTag("zoom_all").assertIsSelected()
    }

    @Test
    fun whateverIsOnTheScreenTheSelectedSoundIsPlayedAndFoundAgain() {
        openAnalysis()
        val chart = compose.onNodeWithTag("chart_likeness").performScrollTo()
        chart.performTouchInput { click(Offset(INSET * width + (1 - INSET) * width * 0.75f, centerY)) }
        compose.waitForIdle()
        tap("zoom_10")
        val line = model.playPosition.value!!
        assertEquals("The line went along", line, middle, 6 * MINUTE)
        assertFalse(exists("show_line_button"))
        // Looking somewhere else changes nothing about it
        compose.onNodeWithTag("night_overview").performSemanticsAction(SemanticsActions.SetProgress) { it(2f * HOUR) }
        compose.waitForIdle()
        assertTrue(exists("show_line_button"))
        screenshot("line-elsewhere")
        tap("show_line_button")
        assertEquals(line, middle, 1_000)
        assertFalse(exists("show_line_button"))
        // Playing leads back to it as well, and the charts follow
        compose.onNodeWithTag("night_overview").performSemanticsAction(SemanticsActions.SetProgress) { it(2f * HOUR) }
        compose.waitForIdle()
        tap("play_night_button")
        assertTrue(model.isPlaying.value)
        assertEquals(line, model.playPosition.value!!, 3_000)
        assertTrue("The charts follow", model.playPosition.value!! in middle - 5 * MINUTE..middle + 5 * MINUTE)
        compose.onNodeWithTag("night_overview").performSemanticsAction(SemanticsActions.SetProgress) { it(2f * HOUR) }
        compose.waitForIdle()
        assertTrue("Looking somewhere else leaves the sound alone", model.isPlaying.value)
        assertEquals(start + 2 * HOUR, middle, 1_000)
    }

    @Test
    fun theEntriesOfTheListAreHeardFromTheWholeNight() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("autoplay_button")
        val events = model.history.value!!.events
        assertTrue("None has a recording of its own", events.size > 5 && events.all { it.audioFilePath == null })
        fun end(event: SnoreEvent) = event.timestamp + (event.durationSeconds * 1000).toLong() + 1_000
        fun listen(seconds: Long) {
            ShadowLooper.idleMainLooper(seconds, TimeUnit.SECONDS)
            compose.waitForIdle()
        }
        // The last one of the night is too short for this
        val (first, second) = model.history.value!!.events.drop(1)
        tap("play_button_${first.id}")
        assertEquals(first.timestamp - 1_000, model.playPosition.value!!, 500)
        assertEquals(first.id, model.playingEventId.value)
        screenshot("list")
        // It ends with the episode, although the file goes on
        scenario.onActivity { model.movePlayLine(end(first) - 3_000) }
        listen(2)
        assertTrue(model.isPlaying.value)
        listen(3)
        assertFalse(model.isPlaying.value)
        assertEquals(end(first), model.playPosition.value!!, 100)
        // Autoplay begins where the line is, and goes on with the next one
        scenario.onActivity { model.movePlayLine(first.timestamp + 5_000) }
        compose.onNodeWithTag("autoplay_button").performClick()
        compose.waitForIdle()
        assertEquals(first.id, model.playingEventId.value)
        scenario.onActivity { model.movePlayLine(end(first) - 1_000) }
        // Without waiting until the list has scrolled there: the simulated clock runs ahead meanwhile
        ShadowLooper.idleMainLooper(1_500, TimeUnit.MILLISECONDS)
        assertEquals(second.id, model.playingEventId.value)
        assertEquals(second.timestamp - 1_000, model.playPosition.value!!, 1_000)
    }

    @Test
    fun aPartOfTheNightCanBeSaved() {
        openAnalysis()
        scenario.onActivity { model.movePlayLine(start + 7 * HOUR) }
        compose.waitForIdle()
        tap("mark_part_button")
        // All of it, and then from the end back to a minute after seven o'clock
        tap("mark_all_button")
        val analysis = compose.onNodeWithTag("part_title", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        assertTrue(analysis, analysis.withPlainSpaces().startsWith("9:30:00 PM"))
        tap("stop_marking_button")
        assertEquals(emptyList<Any>(), compose.onAllNodes(hasTestTag("save_part_button")).fetchSemanticsNodes())
        tap("zoom_1")
        tap("mark_part_button")
        val (from, until) = marked()
        tap("save_part_button")
        val uri = Uri.parse("content://test/part.wav")
        val saved = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(uri, saved)
        scenario.onActivity { activity ->
            val request = shadowOf(activity).nextStartedActivityForResult
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
            val time = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(from))
            assertEquals("SnoreDetector_${time}_Part.wav", request.intent.getStringExtra(Intent.EXTRA_TITLE))
            shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(uri))
        }
        compose.waitUntil(10_000) { !model.exportInProgress.value && saved.size() > 44 }
        assertEquals("Exactly what is between the borders", (until - from) / 1000.0, (saved.size() - 44) / 32_000.0, 0.01)
    }

    /** What is between the borders in the analysis: the section that the line is in, as the settings see it. */
    private fun marked(): Pair<Long, Long> {
        val night = model.history.value!!.nights.first()
        return night.exactTimes(night.entryAt(start + 7 * HOUR)).let { it.first to it.last }
    }

    /** Android puts narrow spaces before AM and PM. */
    private fun String.withPlainSpaces() = replace(Regex("[\\u202f\\u00a0]"), " ")

    private fun assertEquals(message: String, expected: Long, actual: Long, within: Long) =
        assertTrue("$message: ${(actual - start) / 1000} s instead of ${(expected - start) / 1000} s", actual in expected - within..expected + within)

    private fun assertEquals(expected: Long, actual: Long, within: Long) = assertEquals("", expected, actual, within)

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE

        /** The labels at the left side of the charts, as a part of their width. */
        const val INSET = 0.09f
    }
}
