package com.aistudio.snoredetector.afkwd

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.RecordingSettings
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.ui.RecordingModeCard
import com.aistudio.snoredetector.afkwd.ui.recordingsState
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w414dp-h922dp")
class RecordingCardsTest {
    @get:Rule
    val compose = createComposeRule()

    private var recording by mutableStateOf(RecordingSettings())

    private fun mode(mode: RecordingMode) = compose.onNodeWithTag("recording_mode_${mode.name.lowercase()}")

    @Test
    fun onlyOneModeIsOnAtATime() {
        compose.setContent { MyApplicationTheme { RecordingModeCard(recording) { recording = it } } }
        mode(RecordingMode.EPISODES).assertIsSelected()
        for (chosen in listOf(RecordingMode.NIGHTS, RecordingMode.STRONGEST, RecordingMode.OFF, RecordingMode.EPISODES)) {
            mode(chosen).performClick()
            assertEquals(chosen, recording.mode)
            for (other in RecordingMode.entries) if (other == chosen) mode(other).assertIsSelected() else mode(other).assertIsNotSelected()
        }
    }

    @Test
    fun theLengthOfTheLoudestPartCanBeChosen() {
        compose.setContent { MyApplicationTheme { RecordingModeCard(recording) { recording = it } } }
        compose.onNodeWithTag("strongest_seconds_slider").assertDoesNotExist()
        mode(RecordingMode.STRONGEST).performClick()
        val slider = compose.onNodeWithTag("strongest_seconds_slider")
        assertEquals(5f..60f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range)
        for (seconds in listOf(5, 25, 60)) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(seconds.toFloat()) }
            assertEquals(RecordingSettings(RecordingMode.STRONGEST, seconds), recording)
            compose.onNodeWithText("Length: $seconds seconds").assertExists()
        }
        // Another mode leaves it as it is
        mode(RecordingMode.NIGHTS).performClick()
        assertEquals(RecordingSettings(RecordingMode.NIGHTS, 60), recording)
    }

    @Test
    fun theSectionSaysWhatIsRecordedAndForHowLongItIsKept() {
        val texts = ArrayList<String>()
        compose.setContent {
            texts += recordingsState(RecordingSettings(RecordingMode.NIGHTS), KeepRecordings.MONTH)
            texts += recordingsState(RecordingSettings(RecordingMode.STRONGEST), KeepRecordings.ALWAYS)
            texts += recordingsState(RecordingSettings(RecordingMode.OFF), KeepRecordings.WEEK)
        }
        compose.waitForIdle()
        assertEquals(listOf("Whole nights, kept for 1 month", "Only the loudest part, kept for good", "Nothing"), texts.take(3))
    }

    @Test
    fun theTwoSwitchesOfEarlierVersionsBecomeOneChoice() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("test", 0)
        for ((episodes, nights, expected) in listOf(
            Triple(null, null, RecordingMode.EPISODES), Triple(true, false, RecordingMode.EPISODES), Triple(false, null, RecordingMode.OFF),
            // Whole nights have everything that the other one had
            Triple(true, true, RecordingMode.NIGHTS), Triple(false, true, RecordingMode.NIGHTS)
        )) {
            prefs.edit().clear().apply { episodes?.let { putBoolean("saveAudioClips", it) }; nights?.let { putBoolean("recordFullSession", it) } }.commit()
            assertEquals("$episodes, $nights", expected, RecordingSettings.load(prefs).mode)
        }
        RecordingSettings(RecordingMode.STRONGEST, 40).saveTo(prefs)
        assertEquals(RecordingSettings(RecordingMode.STRONGEST, 40), RecordingSettings.load(prefs))
        assertFalse("The old ones are gone", prefs.contains("saveAudioClips") || prefs.contains("recordFullSession"))
        prefs.edit().putInt("strongestSeconds", 4000).putString("recordingMode", "FROM_THE_FUTURE").commit()
        assertEquals(RecordingSettings(RecordingMode.EPISODES, 60), RecordingSettings.load(prefs))
        assertEquals(listOf(0, 60, SnoreMonitor.WHOLE_EPISODE, 0), RecordingMode.entries.map { RecordingSettings(it, 60).secondsPerEpisode })
    }
}
