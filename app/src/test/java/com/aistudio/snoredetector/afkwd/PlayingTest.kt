package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer

/** A recording only plays while it is on the screen, and whoever comes back can go on where it was. See "Playing" in CONCEPT.md. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class PlayingTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val recordings = SessionRecordingStore.directory(app)
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun launch() {
        clear()
        AppTestData.grantPermissions()
        AppTestData.seed()
        // Nothing ends by itself
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000_000_000, 0) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("night_chart")
    }

    @After
    fun close() {
        scenario.close()
        AppTestData.pretendMonitoring(false)
        clear()
    }

    private fun clear() {
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.resetDatabase()
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) = compose.waitUntil(15_000) { exists(tag) }

    private val MainActivity.model get() = viewModels<SnoreViewModel>().value
    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario.onActivity { model = it.model }
            return model
        }
    private val isPlaying get() = model.isPlaying.value
    private val line get() = model.playPosition.value!!
    private val nights: List<HistoryNight> get() = model.history.value!!.nights

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun choose(tab: AppTab) {
        compose.onNodeWithTag(tab.testTag).performClick()
        compose.waitForIdle()
    }

    private fun openList() {
        choose(AppTab.HISTORY)
        waitFor("episode_list")
    }

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag("episode_list").performScrollToNode(hasTestTag(tag))
        compose.waitForIdle()
    }

    private fun open(night: HistoryNight) {
        val tag = "toggle_night_${night.sessions.first().startMillis}"
        scrollTo(tag)
        tap(tag)
    }

    /** How far down the list is. */
    private fun place(): Int = compose.onNodeWithTag("episode_list").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value().toInt()

    private fun listen(seconds: Long) {
        ShadowLooper.idleMainLooper(seconds, TimeUnit.SECONDS)
        compose.waitForIdle()
    }

    private fun screenStaysOn(): Boolean {
        fun View.keeps(): Boolean = keepScreenOn || this is ViewGroup && (0 until childCount).any { getChildAt(it).keeps() }
        var stays = false
        scenario.onActivity { stays = it.window.decorView.keeps() }
        return stays
    }

    /** A night that was measured after all the others. */
    private fun measureAnotherNight() {
        AppTestData.pretendMonitoring(true)
        ShadowLooper.idleMainLooper()
        val start = nights.first().sessions.last().endMillis + DAY / 2
        runBlocking { AppDatabase.getDatabase(app).sessionDao().insertSession(MonitoringSession(startTime = start, endTime = start + 3_600_000, monitoredMinutes = 60.0)) }
        AppTestData.pretendMonitoring(false)
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun itPausesWhenTheAppIsLeftAndNothingStartsByItself() {
        assertFalse(screenStaysOn())
        tap("play_night_button")
        listen(10)
        assertTrue("Otherwise the screen would end it after half a minute", screenStaysOn())
        scenario.recreate()
        waitFor("night_chart")
        assertTrue("Whoever turns the phone still sees it", isPlaying && screenStaysOn())

        scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(isPlaying)
        val left = line
        scenario.moveToState(Lifecycle.State.RESUMED)
        listen(5)
        assertFalse("Nobody wants to be surprised by it", isPlaying || screenStaysOn())
        assertEquals(left, line)
        tap("play_night_button")
        assertTrue(isPlaying)
        assertEquals("It goes on where it was", left.toDouble(), line.toDouble(), 1_000.0)
    }

    @Test
    fun anotherTabPausesItAndHistoryIsAsItWasLeft() {
        openList()
        val night = nights[1]
        open(night)
        val (above, event) = night.events.filter { it.id in night.sounds }.asReversed().drop(1)
        compose.onNodeWithTag("episode_list").performScrollToKey("event_${above.id}")
        compose.waitForIdle()
        tap("play_button_${event.id}")
        listen(3)
        val (place, position) = place() to line
        assertTrue("$place", isPlaying && place > 0)
        assertTrue(position in event.timestamp - 1_000..event.endMillis)

        for (leave in listOf({ choose(AppTab.STATISTICS) }, { scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() } })) {
            leave()
            compose.waitForIdle()
            assertFalse(isPlaying)
            val left = line
            openList()
            assertFalse(isPlaying)
            assertEquals("The list is where it was", place, place())
            assertEquals(left, line)
            assertTrue("The recording says how far it was", exists("play_time"))
            tap("play_button_${event.id}")
            assertTrue(isPlaying)
        }

        // Autoplay goes on there too, not with the first episode on the screen
        choose(AppTab.SETTINGS)
        val left = line
        openList()
        assertTrue(exists("play_button_${above.id}"))
        compose.onNodeWithTag("autoplay_button").performClick()
        compose.waitForIdle()
        assertEquals(event.id, model.playingEventId.value)
        assertTrue("${line - left}", line - left in -1_000..60_000)
    }

    @Test
    fun historyBeginsWithWhatWasMeasuredInTheMeantime() {
        openList()
        val old = nights[2]
        open(old)
        scrollTo("play_button_${old.events.first().id}")
        assertTrue(place() > 0)
        // Choosing History again
        choose(AppTab.HISTORY)
        assertEquals("The newest night", 0, place())

        scrollTo("play_button_${old.events.first().id}")
        choose(AppTab.DASHBOARD)
        measureAnotherNight()
        openList()
        compose.waitUntil(15_000) { nights.size == 4 }
        compose.waitForIdle()
        assertEquals(0, place())
    }

    @Test
    fun theAnalysisStaysOpenUntilThereIsANewerNight() {
        tap("try_settings_button")
        waitFor("zoom_10")
        tap("zoom_10")
        choose(AppTab.SETTINGS)
        choose(AppTab.HISTORY)
        waitFor("zoom_10")
        compose.onNodeWithTag("zoom_10").assertIsSelected()

        choose(AppTab.DASHBOARD)
        measureAnotherNight()
        choose(AppTab.HISTORY)
        waitFor("episode_list")
        assertNull("It is about an older night", model.openedAnalysis.value)

        // Whoever opens it afterwards wants to see it
        scenario.onActivity { it.model.openAnalysis(nights.last().tracedSessions) }
        choose(AppTab.SETTINGS)
        choose(AppTab.HISTORY)
        assertNotNull(model.openedAnalysis.value)
        choose(AppTab.HISTORY)
        assertNull("Choosing History again leads back to the nights", model.openedAnalysis.value)
    }

    @Test
    fun monitoringNeverHearsARecording() {
        tap("play_night_button")
        assertTrue(isPlaying)
        // It can also be started from outside of the app
        AppTestData.pretendMonitoring(true)
        ShadowLooper.idleMainLooper()
        assertFalse(isPlaying)
        // It pauses while a recording is played, as for every other media
        openList()
        tap("play_button_${nights[0].events.last { it.id in nights[0].sounds }.id}")
        assertTrue(isPlaying)
    }

    @Test
    fun theLineIsStillThereAfterAndroidHasClosedTheApp() {
        openList()
        val event = nights[0].events.last { it.id in nights[0].sounds }
        tap("play_button_${event.id}")
        listen(3)
        val saved = Bundle()
        scenario.moveToState(Lifecycle.State.CREATED)
        val left = line
        scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(it, saved) }
        scenario.close()

        // Everything is new now, except for what was saved
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup(saved)
        try {
            waitFor("play_time")
            assertEquals(left, activity.get().model.playPosition.value)
            assertFalse(activity.get().model.isPlaying.value)
            tap("play_button_${event.id}")
            assertEquals(left.toDouble(), activity.get().model.playPosition.value!!.toDouble(), 1_000.0)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    /** With a second one, the first would play on or show settings that have changed in the meantime. */
    @Test
    fun theAppHasOneWindow() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
        // A tap on a notification changes nothing on the screen
        openList()
        tap("play_button_${nights[0].events.last { it.id in nights[0].sounds }.id}")
        scenario.onActivity {
            val first = it.intent
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, Intent(app, MainActivity::class.java))
            it.intent = first // the test recognizes its activity by it
        }
        compose.waitForIdle()
        assertTrue(isPlaying && exists("episode_list"))
    }

    private companion object {
        const val DAY = 24 * 3_600_000L
    }
}
