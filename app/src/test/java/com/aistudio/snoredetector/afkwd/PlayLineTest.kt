package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.media.MediaPlayer
import android.view.KeyEvent
import androidx.activity.viewModels
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.concurrent.TimeUnit
import kotlin.math.abs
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.util.ReflectionHelpers

/** There is one play line in the whole app. It shows and decides which moment of a night can be heard. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h922dp-420dpi")
class PlayLineTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val recordings = SessionRecordingStore.directory(app)
    private lateinit var scenario: ActivityScenario<MainActivity>

    /** The episodes of the last night, oldest first. Every third one has no recording. */
    private lateinit var episodes: List<SnoreEvent>
    private lateinit var trace: Trace
    private var nightStart = 0L

    @Before
    fun launch() {
        AppTestData.resetDatabase()
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.grantPermissions()
        AppTestData.seed()
        // Nothing ends by itself
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000_000_000, 0) }
        val db = AppDatabase.getDatabase(app)
        runBlocking {
            episodes = db.snoreDao().getAllEvents().first().filter { it.sessionId == NIGHT }.sortedBy { it.timestamp }
            trace = TraceCodec.decode(db.traceDao().get(NIGHT)!!.data)!!
            nightStart = db.sessionDao().getSession(NIGHT)!!.startTime
        }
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
    private val line get() = model.playPosition.value
    private val isPlaying get() = model.isPlaying.value
    private val media get() = ReflectionHelpers.getField<MediaPlayer?>(ReflectionHelpers.getField(model, "player"), "mediaPlayer")

    private fun listen(seconds: Long) {
        ShadowLooper.idleMainLooper(seconds, TimeUnit.SECONDS)
        compose.waitForIdle()
    }

    private fun finishPart() {
        shadowOf(media).invokeCompletionListener()
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun openTimeline() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("open_timeline_$NIGHT")
        compose.onNodeWithTag("open_timeline_$NIGHT").performClick()
        waitFor("chart_likeness")
        if (compose.onAllNodes(hasTestTag("play_track")).fetchSemanticsNodes().isEmpty()) waitFor("play_track")
    }

    private fun moveTo(millis: Long, window: LongRange = nightStart..nightStart + 8 * HOUR) {
        compose.onNodeWithTag("play_track").performSemanticsAction(SemanticsActions.SetProgress) { it((millis - window.first).toFloat()) }
        compose.waitForIdle()
    }

    private fun timeText() = compose.onNodeWithTag("play_time", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun assertLineAt(expected: Long, within: Long = 2_100) =
        assertTrue("The line is at ${line?.minus(nightStart)} instead of ${expected - nightStart} ms", abs((line ?: 0) - expected) <= within)

    /** The whole last night in parts of 20 minutes. */
    private fun recordWholeNight() {
        for (n in 0 until 24) {
            val start = nightStart + n * 1_200_000L
            PcmFile(SessionRecordingStore.newRecording(recordings, nightStart), "$start-1200000").write(ShortArray(1600))
        }
        // Any change of the night makes the app look for recordings again
        runBlocking { AppDatabase.getDatabase(app).run { sessionDao().updateSession(sessionDao().getSession(NIGHT)!!.copy(tags = "Whole night")) } }
        compose.waitUntil(10_000) { model.history.value?.nights?.first()?.sound?.isWholeNight == true }
    }

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/line-$name.png") }
    }

    @Test
    fun aNightPlaysFromItsFirstEpisodeToTheLast() {
        openTimeline()
        assertNull("Nothing was touched yet", line)
        compose.onNodeWithTag("selected_sound_card").assertDoesNotExist()
        tap("play_night_button")
        val recorded = episodes.filter { it.audioFilePath != null }
        assertLineAt(recorded[0].recordingStart!!)
        listen(10)
        assertLineAt(recorded[0].recordingStart!! + 10_000)
        screenshot("timeline-playing")
        // Episodes without a recording are left out
        for (next in recorded.drop(1)) {
            finishPart()
            assertLineAt(next.recordingStart!!)
            assertEquals(next.id, model.playingEventId.value)
        }
        finishPart()
        assertFalse(isPlaying)
        assertLineAt(recorded.last().recordingStart!! + (recorded.last().recordingSeconds!! * 1000).toLong(), 1)
        tap("play_night_button")
        assertLineAt(recorded[0].recordingStart!!)
    }

    @Test
    fun pausingKeepsTheLineWhereItIs() {
        openTimeline()
        tap("play_night_button")
        listen(30)
        tap("play_night_button")
        assertFalse(isPlaying)
        val paused = line!!
        assertLineAt(episodes[0].recordingStart!! + 30_000)
        listen(20)
        assertEquals(paused, line)
        tap("play_night_button")
        assertLineAt(paused)
        assertTrue(isPlaying)
    }

    @Test
    fun aTappedSoundShowsItsValuesAndPlaysFromThere() {
        openTimeline()
        compose.onNodeWithTag("chart_loudness").performScrollTo().performTouchInput { click(center) }
        compose.waitForIdle()
        compose.onNodeWithTag("selected_sound_card").assertExists()
        val sound = trace.points.minBy { abs(it.startMillis - 250 - line!!) }
        assertEquals("The line is right before the sound", sound.startMillis - 250.0, line!!.toDouble(), 1.0)
        screenshot("timeline-tapped")
    }

    @Test
    fun whatWasNotRecordedSaysSoAndPlayingGoesOnBehindIt() {
        openTimeline()
        val gap = episodes[1].recordingStart!! + 10 * 60_000
        moveTo(gap)
        assertLineAt(gap, 10)
        assertTrue(timeText(), timeText().endsWith("not recorded"))
        compose.onNodeWithTag("selected_sound_card").assertExists()
        screenshot("timeline-not-recorded")
        tap("play_night_button")
        assertLineAt(episodes[3].recordingStart!!)
        assertFalse("not recorded" in timeText())
        // Putting it where nothing can be heard ends playing, so that the values stay
        moveTo(gap)
        assertFalse(isPlaying)
        assertLineAt(gap, 10)
    }

    @Test
    fun theButtonsLeadFromEpisodeToEpisode() {
        openTimeline()
        tap("next_episode_button")
        assertLineAt(episodes[1].recordingStart!!)
        assertFalse("Nobody asked to play yet", isPlaying)
        tap("play_night_button")
        listen(20)
        tap("previous_episode_button")
        assertLineAt(episodes[1].recordingStart!!)
        tap("previous_episode_button")
        assertLineAt(episodes[0].recordingStart!!)
        repeat(9) { tap("next_episode_button") }
        assertLineAt(episodes[7].recordingStart!!)
        assertTrue("There is no next one, so it goes on", isPlaying)
    }

    @Test
    fun aWholeNightCanBeHeardFromAnyMoment() {
        recordWholeNight()
        openTimeline()
        assertNull(line)
        assertTrue("With the first snoring: ${timeText()}", timeText().isNotEmpty())
        val quiet = nightStart + 3 * HOUR + 47 * 60_000 + 13_000
        moveTo(quiet)
        assertFalse("not recorded" in timeText())
        tap("play_night_button")
        assertLineAt(quiet)
        assertTrue("${media!!.currentPosition}", abs(media!!.currentPosition - (7 * 60_000 + 13_000)) < 2_100)
        listen(60)
        assertLineAt(quiet + 60_000)
        finishPart()
        assertLineAt(nightStart + 4 * HOUR)
        tap("next_episode_button")
        assertLineAt(episodes[7].timestamp - 1_000, 3_000)
        screenshot("timeline-whole-night")
    }

    @Test
    fun theLineFollowsAFingerInTheChartAndBelowIt() {
        recordWholeNight()
        openTimeline()
        val track = compose.onNodeWithTag("play_track").performScrollTo()
        var width = 0f
        track.performTouchInput { width = this.width.toFloat(); click(Offset(width * 0.75f, centerY)) }
        compose.waitForIdle()
        val tapped = line!!
        assertTrue("${(tapped - nightStart) / HOUR.toDouble()} h", tapped - nightStart in 5 * HOUR..6 * HOUR)

        // The same place in a chart is the same moment
        fun drag(tag: String, from: Float, to: Float, holds: Boolean = false) {
            compose.onNodeWithTag(tag).performTouchInput {
                down(Offset(width * from, centerY))
                for (step in 1..10) moveTo(Offset(width * (from + (to - from) * step / 10), centerY), delayMillis = 20)
                if (!holds) up()
            }
            compose.waitForIdle()
        }
        moveTo(nightStart + HOUR)
        drag("chart_repetition", 0.2f, 0.75f)
        assertLineAt(tapped, 60_000)
        moveTo(nightStart + HOUR)
        drag("play_track", 0.3f, 0.75f)
        assertLineAt(tapped, 60_000)

        // While playing, it goes on from where the finger lets go
        tap("play_night_button")
        drag("chart_loudness", 0.75f, 0.5f, holds = true)
        val held = line!!
        assertTrue(held < tapped - HOUR)
        listen(3)
        assertEquals("It stays with the finger", held, line)
        compose.onNodeWithTag("chart_loudness").performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(isPlaying)
        assertLineAt(held)
    }

    @Test
    fun aZoomedChartMovesUnlessTheLineIsHeld() {
        recordWholeNight()
        openTimeline()
        moveTo(nightStart + 4 * HOUR)
        tap("zoom_60")
        fun range() = compose.onNodeWithTag("play_track").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals("One hour around the line", HOUR.toFloat(), range().range.endInclusive, 10f)
        val before = range().current / HOUR
        assertEquals(0.5f, before, 0.01f)
        val chart = compose.onNodeWithTag("chart_likeness")
        fun drag(from: Float, by: Float) {
            chart.performTouchInput {
                down(Offset(width * from, centerY))
                for (step in 1..10) moveTo(Offset(width * (from + by * step / 10), centerY), delayMillis = 20)
                up()
            }
            compose.waitForIdle()
        }
        drag(0.9f, -0.3f)
        assertLineAt(nightStart + 4 * HOUR, 10)
        assertTrue("The chart moved to a later time: ${range().current / HOUR}", range().current / HOUR < before - 0.2f)
        val at = range().current / HOUR
        val inset = 0.09f
        drag(inset + at * (1 - inset), 0.3f)
        assertTrue("The line moved: ${(line!! - nightStart) / 60_000} min", line!! > nightStart + 4 * HOUR + 10 * 60_000)
    }

    @Test
    fun theChartGoesAlongWithTheLine() {
        openTimeline()
        moveTo(episodes[0].recordingStart!! + 5_000)
        tap("zoom_60")
        tap("zoom_10")
        fun current() = compose.onNodeWithTag("play_track").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current / 60_000
        tap("play_night_button")
        finishPart()
        assertLineAt(episodes[1].recordingStart!!)
        assertEquals("The chart shows the next episode a tenth from its left edge", 1f, current(), 0.3f)
        // Whoever looks at something else is left alone
        compose.onNodeWithTag("chart_likeness").performTouchInput { down(center); repeat(8) { moveBy(Offset(-width * 0.05f, 0f), delayMillis = 20) }; up() }
        compose.waitForIdle()
        finishPart()
        assertLineAt(episodes[3].recordingStart!!)
        assertTrue("${current()}", current() !in 0.7f..1.3f)
    }

    @Test
    fun theDashboardPlaysTheLastNightAndTheTimelineGoesOnWithIt() {
        screenshot("dashboard")
        tap("play_night_button")
        assertLineAt(episodes[0].recordingStart!!)
        val loudest = trace.points.filter { sound -> sound.isSnore && episodes.any { it.recordingStart != null && sound.startMillis - it.recordingStart!! in 0..(it.recordingSeconds!! * 1000).toLong() } }.maxBy { it.loudness }
        tap("play_loudest_button")
        assertLineAt(loudest.startMillis - 2_000)
        assertTrue(isPlaying)
        screenshot("dashboard-playing")
        listen(3)
        tap("analyse_section_button")
        waitFor("chart_likeness")
        waitFor("play_track")
        assertTrue("Changing the screen doesn't stop it", isPlaying)
        assertLineAt(loudest.startMillis + 1_000)
        compose.onNode(hasContentDescription("Pause")).assertExists()
        compose.onNodeWithTag("selected_sound_card").assertExists()
    }

    @Test
    fun anEntryOfTheListHasTheLineToo() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("autoplay_button")
        val event = episodes.first()
        compose.onNodeWithTag("play_track").assertDoesNotExist()
        compose.onNodeWithTag("play_button_${event.id}").performClick()
        listen(7)
        val length = event.recordingSeconds!!.toLong()
        assertTrue(timeText(), timeText() in listOf("0:07 of 0:0$length", "0:06 of 0:0$length", "0:07 of ${length / 60}:${(length % 60).toString().padStart(2, '0')}"))
        screenshot("list")
        compose.onNodeWithTag("play_button_${event.id}").performClick()
        assertFalse(isPlaying)
        compose.onNodeWithTag("play_track").assertExists()
        moveTo(event.recordingStart!! + 2_000, event.recordingStart!!..event.recordingStart!! + length * 1000)
        assertTrue(timeText(), timeText().startsWith("0:02"))
        compose.onNodeWithTag("play_button_${event.id}").performClick()
        assertLineAt(event.recordingStart!! + 2_000, 1_000)
        // Another entry takes the line with it
        compose.onNodeWithTag("play_button_${episodes[1].id}").performClick()
        assertLineAt(episodes[1].recordingStart!!)
        assertEquals(1, compose.onAllNodes(hasTestTag("play_track")).fetchSemanticsNodes().size)
    }

    @Test
    fun autoplayGoesOnAfterTheHandleWasMoved() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("autoplay_button")
        compose.onNodeWithTag("autoplay_button").performClick()
        listen(1)
        val event = episodes.first()
        moveTo(event.recordingStart!! + 100_000_000, event.recordingStart!!..event.recordingStart!! + 200_000_000)
        assertTrue("Not even at the very end", isPlaying)
        finishPart()
        assertEquals(episodes[1].id, model.playingEventId.value)
        assertTrue(model.isAutoplaying.value)
    }

    @Test
    fun theLineCanBeMovedWithKeysAndByScreenReaders() {
        openTimeline()
        moveTo(episodes[0].recordingStart!! + 10_000)
        compose.onNodeWithTag("play_track").performScrollTo().requestFocus()
        compose.onNodeWithTag("play_track").performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionRight); pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        assertLineAt(episodes[0].recordingStart!! + 15_000, 10)
        screenshot("timeline-focus")
        val track = compose.onNodeWithTag("play_track").fetchSemanticsNode().config
        assertEquals(listOf("Position of playback"), track[SemanticsProperties.ContentDescription])
        assertEquals(timeText(), track[SemanticsProperties.StateDescription])
        tap("play_night_button")
        assertEquals("Nobody talks into the recording", "", compose.onNodeWithTag("play_track").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun spaceAndLettersWorkOnTheDashboardAndInTheTimeline() {
        fun press(keyCode: Int) {
            scenario.onActivity { activity -> for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) activity.dispatchKeyEvent(KeyEvent(action, keyCode)) }
            compose.waitForIdle()
        }
        press(KeyEvent.KEYCODE_SPACE)
        assertLineAt(episodes[0].recordingStart!!)
        press(KeyEvent.KEYCODE_SPACE)
        assertFalse(isPlaying)
        press(KeyEvent.KEYCODE_N)
        assertLineAt(episodes[1].recordingStart!!)
        press(KeyEvent.KEYCODE_P)
        openTimeline()
        press(KeyEvent.KEYCODE_SPACE)
        assertTrue(isPlaying)
        press(KeyEvent.KEYCODE_N)
        assertLineAt(episodes[1].recordingStart!!)
        press(KeyEvent.KEYCODE_P)
        assertLineAt(episodes[0].recordingStart!!)
        press(KeyEvent.KEYCODE_A)
        assertFalse("Only the list has autoplay", model.isAutoplaying.value)
    }

    private companion object {
        const val NIGHT = 3L
        const val HOUR = 3_600_000L
    }
}
