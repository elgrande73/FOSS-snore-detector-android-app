package com.aistudio.snoredetector.afkwd

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.RecordingMode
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

    private var recording by mutableStateOf(RecordingMode.EPISODES)

    private fun mode(mode: RecordingMode) = compose.onNodeWithTag("recording_mode_${mode.name.lowercase()}")

    @Test
    fun onlyOneModeIsOnAtATime() {
        compose.setContent { MyApplicationTheme { RecordingModeCard(recording, EarState.Missing) { recording = it } } }
        mode(RecordingMode.EPISODES).assertIsSelected()
        for (chosen in listOf(RecordingMode.NIGHTS, RecordingMode.OFF, RecordingMode.EPISODES)) {
            mode(chosen).performClick()
            assertEquals(chosen, recording)
            for (other in RecordingMode.entries) if (other == chosen) mode(other).assertIsSelected() else mode(other).assertIsNotSelected()
        }
    }

    /** Whoever chooses has to know what the AI can do with it later. */
    @Test
    fun itSaysWhatTheAiCanDoWithTheRecordings() {
        var ear by mutableStateOf<EarState>(EarState.Missing)
        compose.setContent { MyApplicationTheme { RecordingModeCard(recording, ear) { recording = it } } }
        val text = compose.onNodeWithTag("recordings_and_ai")
        text.assertTextEquals(
            "The AI (see \"Snore detection\") can only judge a night afterwards if the whole night was recorded. " +
                "Once it is on this phone, it listens along every night, whatever you choose here."
        )
        ear = EarState.Ready(14f)
        text.assertTextEquals("The AI on this phone listens along every night, whatever you choose here.")
        ear = EarState.Unsupported
        text.assertDoesNotExist()
    }

    @Test
    fun theSectionSaysWhatIsRecordedAndForHowLongItIsKept() {
        val texts = ArrayList<String>()
        compose.setContent {
            texts += recordingsState(RecordingMode.NIGHTS, KeepRecordings.MONTH)
            texts += recordingsState(RecordingMode.EPISODES, KeepRecordings.ALWAYS)
            texts += recordingsState(RecordingMode.OFF, KeepRecordings.WEEK)
        }
        compose.waitForIdle()
        assertEquals(listOf("Whole nights, kept for 1 month", "Only episodes, kept for good", "Nothing"), texts.take(3))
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
            assertEquals("$episodes, $nights", expected, RecordingMode.load(prefs))
        }
        RecordingMode.NIGHTS.saveTo(prefs)
        assertEquals(RecordingMode.NIGHTS, RecordingMode.load(prefs))
        assertFalse("The old ones are gone", prefs.contains("saveAudioClips") || prefs.contains("recordFullSession"))
        prefs.edit().putString("recordingMode", "FROM_THE_FUTURE").commit()
        assertEquals(RecordingMode.EPISODES, RecordingMode.load(prefs))
    }
}
