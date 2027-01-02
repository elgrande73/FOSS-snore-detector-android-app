package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.provider.Settings
import android.view.InputEvent
import android.view.KeyEvent
import androidx.activity.viewModels
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.util.ReflectionHelpers

/** Uses the real app the way a person does: keys, taps, scrolling, calls and unplugged headphones. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h922dp-420dpi")
class AppBehaviourTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun launch(permissions: Boolean = true) {
        AppTestData.resetDatabase()
        if (permissions) AppTestData.grantPermissions()
        AppTestData.seed()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    @Before
    fun clipsNeverEndByThemselves() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(CLIP_MS, 0) }
    }

    @After
    fun closeApp() {
        scenario.close()
        AppTestData.resetDatabase()
    }

    private fun press(keyCode: Int, meta: Int = 0) {
        // Through the window, like a real keyboard: Android moves the first focus before the app sees a key
        scenario.onActivity {
            val window = ReflectionHelpers.callInstanceMethod<Any>(it.window.decorView, "getViewRootImpl")
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                ReflectionHelpers.callInstanceMethod<Any?>(
                    window, "dispatchInputEvent",
                    ReflectionHelpers.ClassParameter.from(InputEvent::class.java, KeyEvent(0, 0, action, keyCode, 0, meta))
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun backLeadsToTheDashboardAndEndsTheSelectionFirst() {
        launch()
        openHistory()
        compose.onNodeWithTag("history_menu_button").performClick()
        compose.onNodeWithTag("multi_select_toggle_button").performClick()
        compose.onNodeWithTag("exit_selection_button").assertExists()
        fun back() {
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        back()
        compose.onNodeWithTag("exit_selection_button").assertDoesNotExist()
        compose.onNodeWithTag("autoplay_button").assertExists()
        back()
        compose.onNodeWithTag("dashboard_start_button").assertExists()
        scenario.onActivity { assertFalse(it.isFinishing) }
        back()
        scenario.onActivity { assertTrue(it.isFinishing) }
    }

    @Test
    fun theNoteAfterTheUpdateFromVersion1AppearsOnce() {
        launch()
        compose.onNodeWithTag("update_note").assertIsDisplayed()
        compose.onNodeWithTag("dashboard_start_button").assertIsDisplayed()
        compose.onNodeWithTag("monitoring_reliability_banner").assertDoesNotExist()
        compose.onNodeWithTag("close_update_note").performClick()
        compose.onNodeWithTag("update_note").assertDoesNotExist()
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        compose.onNodeWithTag("dashboard_start_button").assertIsDisplayed()
        compose.onNodeWithTag("update_note").assertDoesNotExist()
    }

    @Test
    fun choosingHistoryAgainLeadsBackToTheList() {
        launch()
        openHistory()
        compose.onNodeWithTag("open_analysis_3").performClick()
        compose.onNodeWithTag("episode_list").assertDoesNotExist()
        openHistory()
        compose.onNodeWithTag("episode_list").assertIsDisplayed()
    }

    @Test
    fun theRunningSessionCannotBeDeleted() {
        launch()
        val running = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
        compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag("delete_section_button")).fetchSemanticsNodes().isNotEmpty() }
        running.value = 3
        compose.waitForIdle()
        compose.onNodeWithTag("delete_section_button").assertDoesNotExist()
        running.value = null
    }

    @Test
    fun aRefusedMicrophoneCanBeAllowedInTheSettings() {
        launch(permissions = false)
        compose.onNodeWithTag("request_permission_button").assertExists()
        // Older nights and their backup are there without it
        openHistory()
        compose.onNodeWithTag("request_permission_button").assertDoesNotExist()
        compose.onNodeWithTag(AppTab.SETTINGS.testTag).performClick()
        compose.onNodeWithTag("settings_list").assertExists()
        compose.onNodeWithTag(AppTab.DASHBOARD.testTag).performClick()
        compose.onNodeWithTag("request_permission_button").performClick()
        scenario.onActivity { activity ->
            // Android answers without asking once it was refused twice
            activity.onRequestPermissionsResult(
                shadowOf(activity).lastRequestedPermission.requestCode, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(PackageManager.PERMISSION_DENIED)
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("open_app_settings_button").performClick()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(app).nextStartedActivity.action)

        AppTestData.grantPermissions()
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithTag("dashboard_start_button").assertExists()
    }

    private fun openHistory() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("autoplay_button")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun playingTag(): String? = compose.onAllNodes(hasStateDescription("Playing")).fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "" }

    private fun clipPlayer(): Any {
        lateinit var player: Any
        scenario.onActivity { player = ReflectionHelpers.getField(it.viewModels<SnoreViewModel>().value, "player") }
        return player
    }

    private fun finishClip() {
        shadowOf(ReflectionHelpers.getField<MediaPlayer>(clipPlayer(), "mediaPlayer")).invokeCompletionListener()
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/app-$name.png") }
    }

    @Test
    fun ctrlNumbersSwitchScreensAndQuestionMarkOpensTheList() {
        launch()
        listOf(AppTab.HISTORY to KeyEvent.KEYCODE_2, AppTab.GUIDE to KeyEvent.KEYCODE_5, AppTab.DASHBOARD to KeyEvent.KEYCODE_1)
            .forEach { (tab, key) ->
                press(key, KeyEvent.META_CTRL_ON)
                compose.onNodeWithTag(tab.testTag).assertIsSelected()
            }
        press(KeyEvent.KEYCODE_SLASH, KeyEvent.META_SHIFT_ON)
        compose.onNodeWithTag("shortcut_list_dialog").assertIsDisplayed()
    }

    @Test
    fun ctrlMStartsAndStopsMonitoring() {
        launch()
        press(KeyEvent.KEYCODE_M)
        assertEquals("A bare letter does nothing", null, shadowOf(app).nextStartedService)

        press(KeyEvent.KEYCODE_M, KeyEvent.META_CTRL_ON)
        assertEquals(SnoreDetectionService::class.java.name, shadowOf(app).nextStartedService.component?.className)
    }

    @Test
    fun theOutlineFollowsTheKeyboardFocus() {
        launch()
        openHistory()
        press(KeyEvent.KEYCODE_TAB)
        val seen = mutableSetOf<String>()
        repeat(8) {
            press(KeyEvent.KEYCODE_TAB)
            pixels() // a frame, which moves the outline
            compose.waitForIdle()
            val bounds = compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
            assertTrue("Outline missing around $bounds", isOutlined(bounds))
            seen += bounds.toString()
            if (it == 4) screenshot("focus")
        }
        assertTrue("Tab has to move on, but only reached $seen", seen.size >= 7)
    }

    /** Whether the dark line runs along the left and right side, just outside [bounds]. */
    private fun isOutlined(bounds: Rect): Boolean {
        val pixels = pixels()
        var width = 0
        scenario.onActivity { width = it.window.decorView.width }
        val gap = 2 * app.resources.displayMetrics.density
        return listOf(bounds.left - gap, bounds.right + gap).map { it.toInt() }.filter { it in 0 until width }.all { x ->
            val color = pixels[bounds.center.y.toInt() * width + x]
            android.graphics.Color.luminance(color) < 0.1f
        }
    }

    private fun pixels(): IntArray {
        lateinit var result: IntArray
        scenario.onActivity {
            val view = it.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            result = IntArray(view.width * view.height).also { p -> bitmap.getPixels(p, 0, view.width, 0, 0, view.width, view.height) }
        }
        return result
    }

    @Test
    fun autoplayGoesDownTheListSkipsMissingAudioAndScrollsAlong() {
        launch()
        openHistory()
        compose.onNodeWithTag("autoplay_button").performClick()
        compose.waitForIdle()

        val played = mutableListOf<String>()
        repeat(AppTestData.NIGHTS * AppTestData.EVENTS_PER_NIGHT) {
            val current = playingTag() ?: return@repeat
            played += current
            compose.onNodeWithTag(current).assertIsDisplayed()
            if (it == 4) screenshot("autoplay")
            finishClip()
        }

        // The newest first. Every third event has no recording. Closed nights open by themselves
        val expected = (24 downTo 1).filter { (it - 1) % 8 % 3 != 2 }.map { "snore_event_card_$it" }
        assertEquals(expected.joinToString().replace("snore_event_card_", ""), played.joinToString().replace("snore_event_card_", ""))
        compose.onNodeWithTag("autoplay_button").assertTextContains("Autoplay")
    }

    @Test
    fun scrollingAwayPausesTheAutoscrollUntilBackToCurrent() {
        launch()
        openHistory()
        compose.onNodeWithTag("autoplay_button").performClick()
        compose.onAllNodesWithTag("back_to_current_button").assertCountEquals(0)

        repeat(3) { compose.onNodeWithTag("episode_list").performTouchInput { swipeUp() } }
        compose.onNodeWithTag("back_to_current_button").assertIsDisplayed()
        finishClip()
        assertEquals("Still playing, but the list stays put", null, playingTag())
        screenshot("back_to_current")

        compose.onNodeWithTag("back_to_current_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("snore_event_card_23").assertIsDisplayed()
        assertEquals("snore_event_card_23", playingTag())
    }

    @Test
    fun historyKeysPlayMoveAndAutoplay() {
        launch()
        openHistory()
        press(KeyEvent.KEYCODE_SPACE)
        val first = playingTag()
        assertEquals("snore_event_card_24", first)
        press(KeyEvent.KEYCODE_N)
        val second = playingTag()
        assertNotEquals(first, second)
        press(KeyEvent.KEYCODE_P)
        assertEquals(first, playingTag())
        press(KeyEvent.KEYCODE_SPACE)
        assertEquals(null, playingTag())

        press(KeyEvent.KEYCODE_A)
        assertEquals("Autoplay starts with the last chosen recording", first, playingTag())
        finishClip()
        assertEquals(second, playingTag())
    }

    @Test
    fun aCallAndUnpluggedHeadphonesStopAutoplay() {
        launch()
        openHistory()
        compose.onNodeWithTag("autoplay_button").performClick()
        compose.waitForIdle()
        val audio = shadowOf(ReflectionHelpers.getField<AudioManager>(clipPlayer(), "audioManager"))
        assertTrue("Asks other players to stop", audio.lastAudioFocusRequest != null)
        ReflectionHelpers.getField<AudioManager.OnAudioFocusChangeListener>(clipPlayer(), "focusListener")
            .onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        compose.waitForIdle()
        assertEquals(null, playingTag())

        compose.onNodeWithTag("autoplay_button").performClick()
        compose.waitForIdle()
        assertTrue(playingTag() != null)
        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        ShadowLooper.idleMainLooper()
        compose.waitForIdle()
        assertEquals(null, playingTag())
    }

    @Test
    fun androidOnlyAsksAfterTheAppHasSaidWhatItIsFor() {
        launch(permissions = false)
        assertEquals("Nothing at the start", emptyList<String>(), requestedPermissions())
        compose.onNodeWithTag("request_permission_button").performClick()
        assertEquals(
            listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), requestedPermissions()
        )
        scenario.close()

        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        compose.onNodeWithTag("request_permission_button").performClick()
        assertEquals("Notifications only once", listOf(Manifest.permission.RECORD_AUDIO), requestedPermissions())
    }

    private fun requestedPermissions(): List<String> {
        var requested = emptyList<String>()
        scenario.onActivity { requested = shadowOf(it).lastRequestedPermission?.requestedPermissions.orEmpty().toList() }
        return requested
    }

    @Test
    fun theDashboardShowsTheLastNightAndTheAlertSwitchAlwaysHasItsWarning() {
        launch()
        compose.onNodeWithTag("decibel_dial").assertDoesNotExist()
        // It appears when all of the night is known
        compose.waitUntil(10_000) { exists("last_night_card") }
        compose.onNodeWithTag("last_night_card").assertIsDisplayed()
        screenshot("dashboard")
        compose.onNodeWithTag(AppTab.SETTINGS.testTag).performClick()
        val list = compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
        list.performScrollToNode(hasTestTag("section_night"))
        compose.onNodeWithTag("section_night").performClick()
        list.performScrollToNode(hasTestTag("notify_on_snore_card"))
        compose.onNodeWithTag("snore_alert_warning").performScrollTo().assertIsDisplayed()
        screenshot("notification_warning")
    }

    @Test
    fun aPauseSaysWhyAndNothingSeemsToBeMeasured() {
        launch()
        AppTestData.pretendMonitoring(true)
        compose.waitForIdle()
        try {
            for ((reason, text) in listOf(Gap.MEDIA to "Paused for media", Gap.CALL to "Paused for a call")) {
                AppTestData.pretendPause(reason)
                compose.waitForIdle()
                compose.onNodeWithTag("dashboard_status").assertTextEquals(text)
                compose.onNodeWithTag("pause_card").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("microphone off").assertExists()
                for (tag in listOf("live_chart", "dashboard_microphone", "last_sound_card")) assertFalse("$reason: $tag", exists(tag))
                assertEquals("A call always pauses", reason == Gap.MEDIA, exists("keep_listening_button"))
                screenshot("paused-$reason")
            }
            AppTestData.pretendPause(Gap.MEDIA)
            compose.onNodeWithTag("keep_listening_button").performScrollTo().performClick()
            scenario.onActivity { assertFalse(it.viewModels<SnoreViewModel>().value.pausesForMedia.value) }
        } finally {
            AppTestData.pretendMonitoring(false)
        }
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theAnalysisShowsASoundAndTriesOtherSettingsOnThatNight() {
        launch()
        openHistory()
        compose.onAllNodes(hasText("Analysis"))[0].performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("chart_likeness")).fetchSemanticsNodes().isNotEmpty() }
        screenshot("analysis")

        compose.onNodeWithTag("chart_likeness").performTouchInput { click(center) }
        compose.onNodeWithTag("sound_title", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertFalse(exists("tried_settings"))
        val before = compose.onNodeWithTag("found_text").fetchSemanticsNode().config[SemanticsProperties.Text].toString()
        compose.onNodeWithTag("try_likeness").performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
        val after = compose.onNodeWithTag("found_text").fetchSemanticsNode().config[SemanticsProperties.Text].toString()
        assertNotEquals(before, after)

        compose.onNodeWithTag("apply_tried_button").performClick()
        scenario.onActivity { assertEquals(30f, it.viewModels<SnoreViewModel>().value.detection.value.minLikeness) }
        compose.onNodeWithTag("analysis_back_button").performScrollTo().performClick()
        compose.onNodeWithTag("episode_list").assertIsDisplayed()
    }

    private fun newestNight() = runBlocking { AppDatabase.getDatabase(app).sessionDao().getAllSessionsOnce().maxOf { it.startTime } }

    @Test
    fun aSessionCanBeDeleted() {
        launch()
        openHistory()
        val nights = { compose.onAllNodes(hasText("Analysis")).fetchSemanticsNodes().size }
        val before = nights()
        compose.onNodeWithTag("history_menu_button").performClick()
        compose.onNodeWithTag("multi_select_toggle_button").performClick()
        compose.onAllNodes(hasTestTag("select_night_${newestNight()}"))[0].performClick()
        compose.onNodeWithTag("delete_selected_button").performClick()
        compose.onNodeWithTag("delete_entry").performClick()
        runBlocking {
            val db = AppDatabase.getDatabase(app)
            compose.waitUntil(10_000) { runBlocking { db.sessionDao().getAllSessionsOnce().size } == AppTestData.NIGHTS - 1 }
            assertEquals((AppTestData.NIGHTS - 1) * AppTestData.EVENTS_PER_NIGHT, db.snoreDao().getAllEvents().first().size)
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("episode_list")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(before >= 1)
    }

    @Test
    fun navigationMovesToTheSideWhereTheScreenIsLowOrWide() {
        for ((size, isRail) in listOf(
            "w320dp-h568dp" to false, "w360dp-h800dp" to false, "w414dp-h922dp" to false,
            "w922dp-h414dp" to true, "w410dp-h414dp" to true, "w840dp-h900dp" to true
        )) {
            RuntimeEnvironment.setQualifiers("$size-mdpi")
            launch()
            compose.onAllNodesWithTag("app_navigation_rail").assertCountEquals(if (isRail) 1 else 0)
            compose.onAllNodesWithTag("app_bottom_bar").assertCountEquals(if (isRail) 0 else 1)
            screenshot("size-$size")
            scenario.close()
        }
        launch()
    }

    private companion object {
        // Longer than any test: the simulated clock runs ahead while the list scrolls
        const val CLIP_MS = 1_000_000_000
    }
}
