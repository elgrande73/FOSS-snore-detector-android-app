package com.aistudio.snoredetector.afkwd

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.ui.LastSoundCard
import com.aistudio.snoredetector.afkwd.ui.SnoreEventCard
import com.aistudio.snoredetector.afkwd.ui.ThresholdCard
import com.aistudio.snoredetector.afkwd.ui.detectionCriteria
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class ThresholdAndDetailsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private var value by mutableFloatStateOf(60f)

    private fun showCard() = compose.setContent {
        MyApplicationTheme {
            ThresholdCard(
                title = "Likeness", purpose = "How alike.", details = "More to know.", value = value, default = 60f,
                onValueChange = { value = it }, valueRange = 20f..90f, valueText = { "At least %.0f%%".format(Locale.US, it) },
                testTag = "card"
            )
        }
    }

    private fun slideTo(position: Float) = compose.onNodeWithTag("card_slider")
        .performSemanticsAction(SemanticsActions.SetProgress) { it(position) }

    @Test
    fun rightIsStricter() {
        showCard()
        compose.onNodeWithText("Default").assertExists()
        slideTo(80f)
        assertEquals(80f, value, 0.0001f)
        compose.onNodeWithText("Stricter than default").assertExists()
        slideTo(30f)
        assertEquals(30f, value, 0.0001f)
        compose.onNodeWithText("More sensitive than default").assertExists()
        compose.onNodeWithText("At least 30%").assertExists()
    }

    @Test
    fun theInformationOpensOnRequest() {
        showCard()
        compose.onNodeWithTag("card_details").assertDoesNotExist()
        compose.onNodeWithTag("card_info").performClick()
        compose.onNodeWithTag("card_details").assertExists()
        compose.onNodeWithTag("card_info").performClick()
        compose.onNodeWithTag("card_details").assertDoesNotExist()
    }

    @Test
    fun aPresetSetsAllCriteriaAndOwnValuesAreRecognised() {
        var config by mutableStateOf(DetectionConfig())
        compose.setContent { MyApplicationTheme { LazyColumn { detectionCriteria(config) { config = it } } } }
        compose.onNodeWithTag("preset_BALANCED").assertIsSelected()
        compose.onNodeWithTag("preset_STRICT").performClick()
        assertEquals(DetectionPreset.STRICT.applyTo(DetectionConfig()), config)
        compose.onNodeWithTag("preset_STRICT").assertIsSelected()
        compose.onNodeWithTag("criterion_loudness_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        compose.onNodeWithTag("preset_STRICT").assertIsNotSelected()
        compose.onNodeWithTag("preset_description").assertTextContains("Your own values", substring = true)
    }

    @Test
    fun theLastSoundSaysWhyItDoesNotCount() {
        fun sound(change: Float) = Sound(0, 1.2f, 18f, -60f, -55f, SoundMeasures(change, 4f, 0.4f, 0.8f), FloatArray(19) { 1f })
        var sound by mutableStateOf<Sound?>(null)
        compose.setContent { MyApplicationTheme { LastSoundCard(sound, DetectionConfig()) } }
        compose.onNodeWithText("Nothing has stood out", substring = true).assertExists()
        sound = sound(9f)
        compose.onNodeWithTag("criterion_result_loudness").assertTextContains("Loudness: 18 dB above the room")
        compose.onNodeWithText("Not a snore: changes too much", substring = true).assertExists()
        sound = sound(1f)
        compose.onNodeWithText("Could be a snore", substring = true).assertExists()
    }

    @Test
    fun anEventShowsItsGradeAndTheNumbersOnlyOnRequest() {
        val event = SnoreEvent(1, 0, 6.0, maxDb = 52f, peakDb = 58f, aboveRoomDb = 21f, likeness = 83f, snoreCount = 2)
        compose.setContent {
            MyApplicationTheme {
                SnoreEventCard(
                    event = event, intensity = SnoreIntensity(IntensityGrade.STRONG, 21f), isPlaying = false,
                    onPlay = {}, onShare = {}, onSave = {}, onDelete = {}
                )
            }
        }
        compose.onNodeWithTag("intensity_1", useUnmergedTree = true).assertContentDescriptionEquals("Intensity: Strong, 3 of 4")
        compose.onNodeWithText("Snore likeness").assertDoesNotExist()
        compose.onNodeWithTag("event_1_toggle").performClick()
        compose.onNodeWithText("Snore likeness").assertExists()
        compose.onNodeWithText("83%").assertExists()
        compose.onNodeWithText("21 dB").assertExists()
    }
}
