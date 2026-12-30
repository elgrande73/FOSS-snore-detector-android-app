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
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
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
    private val recorded get() = episodes.filterIndexed { index, _ -> index % 3 != 2 }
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

    private fun openHistory() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("autoplay_button")
    }

    /** The first episodes of a night are at the bottom of the list. */
    private fun scrollTo(event: SnoreEvent) {
        compose.onNodeWithTag("episode_list").performScrollToNode(hasTestTag("play_button_${event.id}"))
        compose.waitForIdle()
    }

    private fun moveTo(millis: Long, tag: String = "night_chart", from: Long = night.range.first) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.SetProgress) { it((millis - from).toFloat()) }
        compose.waitForIdle()
    }

    private val night get() = model.history.value!!.nights.first()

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
        assertNull("Nothing was touched yet", line)
        tap("play_night_button")
        assertLineAt(recorded[0].heardFrom)
        listen(10)
        assertLineAt(recorded[0].heardFrom + 10_000)
        // Episodes without a recording are left out
        for (next in recorded.drop(1)) {
            finishPart()
            assertLineAt(next.heardFrom)
        }
        finishPart()
        assertFalse(isPlaying)
        assertLineAt(recorded.last().heardUntil, 1)
        tap("play_night_button")
        assertLineAt(recorded.last().heardFrom)
    }

    @Test
    fun pausingKeepsTheLineWhereItIs() {
        tap("play_night_button")
        listen(30)
        tap("play_night_button")
        assertFalse(isPlaying)
        val paused = line!!
        assertLineAt(episodes[0].heardFrom + 30_000)
        listen(20)
        assertEquals(paused, line)
        tap("play_night_button")
        assertLineAt(paused)
        assertTrue(isPlaying)
    }

    @Test
    fun aWholeNightCanBeHeardFromAnyMoment() {
        recordWholeNight()
        val quiet = nightStart + 3 * HOUR + 47 * 60_000 + 13_000
        moveTo(quiet)
        tap("play_night_button")
        assertLineAt(quiet)
        assertTrue("${media!!.currentPosition}", abs(media!!.currentPosition - (7 * 60_000 + 13_000)) < 2_100)
        listen(60)
        assertLineAt(quiet + 60_000)
        finishPart()
        assertLineAt(nightStart + 4 * HOUR)
        tap("legend_snoring")
        tap("previous_episode_button")
        assertLineAt(episodes[6].timestamp - 1_000, 3_000)
        assertTrue(isPlaying)
    }

    @Test
    fun theLineFollowsAFingerInTheChart() {
        recordWholeNight()
        val chart = compose.onNodeWithTag("night_chart").performScrollTo()
        fun drag(from: Float, to: Float, holds: Boolean = false) {
            chart.performTouchInput {
                down(Offset(width * from, centerY))
                for (step in 1..10) moveTo(Offset(width * (from + (to - from) * step / 10), centerY), delayMillis = 20)
                if (!holds) up()
            }
            compose.waitForIdle()
        }
        drag(0.2f, 0.9f)
        assertLineAt(nightStart + 7 * HOUR + 12 * 60_000, 5 * 60_000)

        // While playing, it goes on from where the finger lets go
        tap("play_night_button")
        drag(0.9f, 0.55f, holds = true)
        val held = line!!
        assertTrue(held < nightStart + 5 * HOUR)
        listen(3)
        assertEquals("It stays with the finger", held, line)
        chart.performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(isPlaying)
        assertLineAt(held)
    }

    @Test
    fun aCloserLookGoesAlongWithTheLineUnlessSomebodyLooksAway() {
        moveTo(episodes[0].heardFrom + 5_000)
        val chart = compose.onNodeWithTag("night_chart").performScrollTo()
        repeat(2) { chart.performTouchInput { doubleClick(Offset(width * 30f / 480f, centerY)) } }
        compose.waitForIdle()
        fun range() = chart.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals("Ten minutes", 600_000f, range().range.endInclusive, 10f)
        tap("play_night_button")
        finishPart()
        assertLineAt(episodes[1].heardFrom)
        assertEquals("The chart shows the next episode a tenth from its left edge", 60_000f, range().current, 20_000f)
        // Away from the line, a finger moves the chart
        chart.performTouchInput { down(center); repeat(8) { moveBy(Offset(-width * 0.05f, 0f), delayMillis = 20) }; up() }
        compose.waitForIdle()
        assertTrue(isPlaying)
        finishPart()
        assertLineAt(episodes[3].heardFrom)
        assertEquals("Whoever looks at something else is left alone", 600_000f, range().current, 10f)
        assertEquals(600_000f, range().range.endInclusive, 10f)
        screenshot("closer")
    }

    @Test
    fun theLoudestSnoreIsOneTapAwayAndTheAnalysisGoesOnWithIt() {
        val loudest = trace.points.filter { sound -> sound.isSnore && recorded.any { sound.startMillis in it.heardFrom..it.heardUntil } }.maxBy { it.loudness }
        waitFor("play_loudest_button")
        tap("play_loudest_button")
        assertLineAt(loudest.startMillis - 2_000)
        assertTrue(isPlaying)
        listen(3)
        tap("analyse_section_button")
        waitFor("selected_sound")
        assertTrue("Changing the screen doesn't stop it", isPlaying)
        assertLineAt(loudest.startMillis + 1_000)
        compose.onNode(hasContentDescription("Pause")).assertExists()
        assertTrue("It says what can be heard", compose.onNodeWithTag("sound_text", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString().startsWith("Counted as a snore"))
    }

    @Test
    fun anEntryOfTheListHasTheLineToo() {
        openHistory()
        val event = episodes.first()
        scrollTo(event)
        compose.onNodeWithTag("play_track").assertDoesNotExist()
        compose.onNodeWithTag("play_button_${event.id}").performClick()
        listen(7)
        val length = (event.heardUntil - event.heardFrom) / 1000
        assertTrue(timeText(), timeText() in listOf("0:07 of 0:0$length", "0:06 of 0:0$length", "0:07 of ${length / 60}:${(length % 60).toString().padStart(2, '0')}"))
        screenshot("list")
        compose.onNodeWithTag("play_button_${event.id}").performClick()
        assertFalse(isPlaying)
        compose.onNodeWithTag("play_track").assertExists()
        moveTo(event.heardFrom + 2_000, "play_track", event.heardFrom)
        assertTrue(timeText(), timeText().startsWith("0:02"))
        compose.onNodeWithTag("play_button_${event.id}").performClick()
        assertLineAt(event.heardFrom + 2_000, 1_000)
        // Another entry takes the line with it
        compose.onNodeWithTag("play_button_${episodes[1].id}").performClick()
        assertLineAt(episodes[1].heardFrom)
        assertEquals(1, compose.onAllNodes(hasTestTag("play_track")).fetchSemanticsNodes().size)
    }

    @Test
    fun autoplayGoesOnAfterTheHandleWasMoved() {
        openHistory()
        compose.onNodeWithTag("autoplay_button").performClick()
        listen(1)
        val (event, next) = episodes.asReversed()
        moveTo(event.heardFrom + 100_000_000, "play_track", event.heardFrom)
        assertTrue("Not even at the very end", isPlaying)
        finishPart()
        assertEquals(next.id, model.playingEventId.value)
        assertTrue(model.isAutoplaying.value)
    }

    @Test
    fun theHandleInTheListCanBeMovedWithKeysAndByScreenReaders() {
        openHistory()
        scrollTo(episodes[0])
        tap("play_button_${episodes[0].id}")
        tap("play_button_${episodes[0].id}")
        moveTo(episodes[0].heardFrom + 10_000, "play_track", episodes[0].heardFrom)
        compose.onNodeWithTag("play_track").performScrollTo().requestFocus()
        compose.onNodeWithTag("play_track").performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionRight); pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        assertLineAt(episodes[0].heardFrom + 15_000, 10)
        val track = compose.onNodeWithTag("play_track").fetchSemanticsNode().config
        assertEquals(listOf("Position of playback"), track[SemanticsProperties.ContentDescription])
        assertEquals(timeText(), track[SemanticsProperties.StateDescription])
        tap("play_button_${episodes[0].id}")
        assertEquals("Nobody talks into the recording", "", compose.onNodeWithTag("play_track").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun spaceAndLettersWorkOnTheDashboardAndInTheAnalysis() {
        fun press(keyCode: Int) {
            scenario.onActivity { activity -> for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) activity.dispatchKeyEvent(KeyEvent(action, keyCode)) }
            compose.waitForIdle()
        }
        press(KeyEvent.KEYCODE_SPACE)
        assertLineAt(episodes[0].heardFrom)
        press(KeyEvent.KEYCODE_SPACE)
        assertFalse(isPlaying)
        press(KeyEvent.KEYCODE_N)
        assertLineAt(episodes[1].heardFrom)
        press(KeyEvent.KEYCODE_P)
        assertLineAt(episodes[0].heardFrom)
        tap("analyse_section_button")
        waitFor("selected_sound")
        press(KeyEvent.KEYCODE_SPACE)
        assertTrue(isPlaying)
        press(KeyEvent.KEYCODE_SPACE)
        // There, N and P lead from sound to sound
        val from = trace.points.indexOfFirst { it.startMillis >= episodes[0].timestamp + 60_000 }
        scenario.onActivity { model.movePlayLine(trace.points[from].startMillis) }
        press(KeyEvent.KEYCODE_N)
        assertLineAt(trace.points[from + 1].startMillis - 250, 1)
        press(KeyEvent.KEYCODE_P)
        assertLineAt(trace.points[from].startMillis - 250, 1)
        press(KeyEvent.KEYCODE_A)
        assertFalse("Only the list has autoplay", model.isAutoplaying.value)
    }

    private companion object {
        const val NIGHT = 3L
        const val HOUR = 3_600_000L
    }
}
