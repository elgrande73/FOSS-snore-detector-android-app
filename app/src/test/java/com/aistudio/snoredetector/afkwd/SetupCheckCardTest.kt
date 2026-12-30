package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.media.AudioRecord
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.SetupCheckProblem
import com.aistudio.snoredetector.afkwd.audio.SetupCheckState
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.CriterionResult
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SetupCheck
import com.aistudio.snoredetector.afkwd.dsp.SetupCheckReport
import com.aistudio.snoredetector.afkwd.dsp.SetupVerdict
import com.aistudio.snoredetector.afkwd.ui.SettingsTab
import com.aistudio.snoredetector.afkwd.ui.SetupCheckCardContent
import com.aistudio.snoredetector.afkwd.ui.StopSetupCheckWhenLeaving
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class SetupCheckCardTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val report = SetupCheckReport(
        roomDb = 31.3f,
        verdict = SetupVerdict.NOT_DETECTED,
        criteria = listOf(
            CriterionResult(Criterion.LOUDNESS, 18.4f, 7f),
            CriterionResult(Criterion.LIKENESS, 84f, 60f),
            CriterionResult(Criterion.REPETITION, 2f, 3f)
        ),
        rejection = Rejection.NOT_REPEATED,
        suggestion = DetectionConfig(minSeries = 2)
    )

    private var config by mutableStateOf(DetectionConfig())
    private val finished = SetupCheckState.Finished(SetupCheck(31.3f, hasSignal = true, emptyList()))

    private fun setCard(
        state: SetupCheckState,
        report: SetupCheckReport? = null,
        isMonitoring: Boolean = false,
        onStart: () -> Unit = {},
        onStop: () -> Unit = {},
        onRequestPermission: () -> Unit = {}
    ) {
        composeTestRule.setContent {
            MyApplicationTheme {
                SetupCheckCardContent(state, report, isMonitoring, config, onStart, onStop, onRequestPermission, { config = it })
            }
        }
    }

    @Test
    fun idleCardOffersTheCheck() {
        var started = 0
        setCard(SetupCheckState.Idle, onStart = { started++ })

        composeTestRule.onNodeWithText("Test your setup").assertIsDisplayed()
        composeTestRule.onNodeWithTag("setup_check_start").assertIsEnabled().performClick()

        assertEquals(1, started)
    }

    @Test
    fun checkCannotBeStartedWhileMonitoring() {
        var started = 0
        setCard(SetupCheckState.Idle, isMonitoring = true, onStart = { started++ })

        composeTestRule.onNodeWithTag("setup_check_start").assertIsNotEnabled().performClick()

        assertEquals(0, started)
        composeTestRule.onNodeWithText("Stop monitoring on the Dashboard to run the test.").assertIsDisplayed()
    }

    @Test
    fun runningCheckPromptsForQuietThenForTheSoundAndCanBeCancelled() {
        var state by mutableStateOf<SetupCheckState>(SetupCheckState.Running(3))
        var stopped = 0
        composeTestRule.setContent {
            MyApplicationTheme {
                SetupCheckCardContent(state, null, false, DetectionConfig(), {}, { stopped++ }, {})
            }
        }

        composeTestRule.onNodeWithTag("setup_check_prompt").assertTextContains("Stay quiet", substring = true)
        composeTestRule.onNodeWithText("37 s left").assertIsDisplayed()

        state = SetupCheckState.Running(10, soundsHeard = 2)
        composeTestRule.onNodeWithTag("setup_check_prompt").assertTextContains("Now snore six times", substring = true)
        composeTestRule.onNodeWithText("30 s left, sounds heard: 2").assertIsDisplayed()

        composeTestRule.onNodeWithTag("setup_check_cancel").performClick()
        assertEquals(1, stopped)
    }

    @Test
    fun reportShowsTheRoomAndEveryCriterionWithItsOutcome() {
        setCard(finished, report)

        composeTestRule.onNodeWithTag("setup_check_room").assertTextContains("Your room: about 31 dB, quiet")
        composeTestRule.onNodeWithTag("criterion_result_loudness")
            .assertTextContains("Loudness: 18 dB above the room").assertContentDescriptionEquals("Met")
        composeTestRule.onNodeWithTag("criterion_result_repetition")
            .assertTextContains("Repetition: 2 in a row").assertContentDescriptionEquals("Not met")
        composeTestRule.onNodeWithTag("setup_check_verdict").assertTextContains("don't count as snores: too few similar sounds in a row", substring = true)
        composeTestRule.onNodeWithTag("setup_check_start").assertTextContains("Test again")
    }

    @Test
    fun aSuggestionIsTriedWithOneTap() {
        setCard(finished, report)
        composeTestRule.onNodeWithText("Only one thing was missing", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("setup_check_try_suggestion").assertTextContains("Try at least 2 in a row").performClick()
        assertEquals(DetectionConfig(minSeries = 2), config)
    }

    @Test
    fun mediaPlaybackIsExplained() {
        setCard(SetupCheckState.Failed(SetupCheckProblem.PAUSED_FOR_MEDIA))
        composeTestRule.onNodeWithText("Media is playing", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("setup_check_start").assertTextContains("Test again")
    }

    @Test
    fun silentInputHidesMeaninglessMeasurements() {
        setCard(finished, SetupCheckReport(0f, SetupVerdict.NO_SIGNAL))

        composeTestRule.onNodeWithTag("setup_check_verdict")
            .assertTextContains("only delivered silence", substring = true)
        composeTestRule.onNodeWithTag("setup_check_room").assertDoesNotExist()
        composeTestRule.onNodeWithTag("criterion_result_loudness").assertDoesNotExist()
    }

    @Test
    fun missingPermissionOffersTheRequestInsteadOfTheCheck() {
        var requested = 0
        var started = 0
        setCard(
            SetupCheckState.Failed(SetupCheckProblem.PERMISSION_MISSING),
            onStart = { started++ },
            onRequestPermission = { requested++ }
        )

        composeTestRule.onNodeWithText("The test needs the microphone.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("setup_check_start")
            .assertTextContains("Allow the microphone")
            .performClick()

        assertEquals(1, requested)
        assertEquals(0, started)
    }

    @Test
    fun micFailureCanBeRetried() {
        var started = 0
        setCard(SetupCheckState.Failed(SetupCheckProblem.MIC_UNAVAILABLE), onStart = { started++ })

        composeTestRule.onNodeWithTag("setup_check_start").assertTextContains("Test again").performClick()

        assertEquals(1, started)
    }

    private class TestOwner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun leavingTheForegroundStopsTheCheck() {
        val owner = TestOwner().apply { registry.currentState = Lifecycle.State.RESUMED }
        var left = 0
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                StopSetupCheckWhenLeaving(onLeave = { left++ })
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(0, left)

        composeTestRule.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }

        assertEquals(1, left)
    }

    @Test
    fun leavingTheScreenStopsTheCheck() {
        var left = 0
        var onScreen by mutableStateOf(true)
        composeTestRule.setContent {
            if (onScreen) StopSetupCheckWhenLeaving(onLeave = { left++ })
        }
        composeTestRule.waitForIdle()
        assertEquals(0, left)

        onScreen = false
        composeTestRule.waitForIdle()

        assertEquals(1, left)
    }

    /** Real ViewModel, SettingsTab and AudioRecord path, on Robolectric's fake recorder. */
    private inner class LiveCheck {
        val record = AtomicReference<AudioRecord?>(null)
        val viewModel: SnoreViewModel

        init {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
            ShadowAudioRecord.setSourceProvider { audioRecord ->
                record.set(audioRecord)
                object : ShadowAudioRecord.AudioRecordSource {
                    override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                        Thread.sleep(50) // stays Running for the whole test
                        return size
                    }
                }
            }
            viewModel = AppTestData.viewModel(app)
        }

        fun awaitRunning() = composeTestRule.waitUntil(5_000) {
            viewModel.setupCheck.state.value is SetupCheckState.Running && record.get() != null
        }
    }

    private var liveCheck: LiveCheck? = null

    @After
    fun stopLiveCheck() {
        ShadowAudioRecord.clearSource()
        liveCheck?.viewModel?.setupCheck?.stop()
        AppTestData.resetDatabase()
    }

    @Test
    fun checkSurvivesScrollingTheCardOutOfViewAndStopsWhenTheTabLeaves() {
        val live = LiveCheck().also { liveCheck = it }
        var onSettingsTab by mutableStateOf(true)
        composeTestRule.setContent {
            MyApplicationTheme {
                if (onSettingsTab) SettingsTab(live.viewModel)
            }
        }

        composeTestRule.onNodeWithTag("setup_check_start").performClick()
        live.awaitRunning()

        val list = composeTestRule.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasTestTag("section_detection"))
        composeTestRule.onNodeWithTag("section_detection").performClick()
        list.performScrollToNode(hasTestTag("reset_settings_card"))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("setup_check_card").assertDoesNotExist()
        assertTrue(live.viewModel.setupCheck.state.value is SetupCheckState.Running)

        onSettingsTab = false
        composeTestRule.waitForIdle()
        composeTestRule.waitUntil(5_000) { live.viewModel.setupCheck.state.value == SetupCheckState.Idle }

        assertEquals(AudioRecord.STATE_UNINITIALIZED, live.record.get()?.state)
    }
}
