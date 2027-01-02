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
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.ui.LastSoundCard
import com.aistudio.snoredetector.afkwd.ui.SnoreEventCard
import com.aistudio.snoredetector.afkwd.ui.ThresholdCard
import com.aistudio.snoredetector.afkwd.ui.detectionCriteria
import com.aistudio.snoredetector.afkwd.ui.format
import com.aistudio.snoredetector.afkwd.ui.formatLimit
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import com.aistudio.snoredetector.afkwd.viewmodel.EarController
import java.util.Locale
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
    @Config(qualifiers = "h1600dp")
    fun aPresetSetsAllCriteriaAndOwnValuesAreRecognised() {
        var config by mutableStateOf(DetectionConfig())
        compose.setContent { MyApplicationTheme { LazyColumn { detectionCriteria(EarController(RuntimeEnvironment.getApplication(), MainScope()), config, roomDb = null, showsFineTuning = true, onShowFineTuning = {}) { config = it } } } }
        compose.onNodeWithTag("criterion_loudness_meaning").assertDoesNotExist()
        compose.onNodeWithTag("preset_BALANCED").assertIsSelected()
        compose.onNodeWithTag("preset_LOUD_ONLY").performClick()
        assertEquals(DetectionPreset.LOUD_ONLY.applyTo(DetectionConfig()), config)
        compose.onNodeWithTag("preset_LOUD_ONLY").assertIsSelected()
        compose.onNodeWithTag("criterion_loudness_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        compose.onNodeWithTag("preset_LOUD_ONLY").assertIsNotSelected()
        compose.onNodeWithTag("preset_description").assertTextContains("Your own values", substring = true)
    }

    @Test
    @Config(qualifiers = "h1600dp")
    fun theLimitOfTheLoudnessSaysWhatItMeantInTheLastNight() {
        var config by mutableStateOf(DetectionConfig())
        compose.setContent { MyApplicationTheme { LazyColumn { detectionCriteria(EarController(RuntimeEnvironment.getApplication(), MainScope()), config, roomDb = 33, showsFineTuning = true, onShowFineTuning = {}) { config = it } } } }
        compose.onNodeWithTag("criterion_loudness_meaning").assertTextContains("In your latest night, that was from 40 dB on.")
        compose.onNodeWithTag("criterion_loudness_slider").performSemanticsAction(SemanticsActions.SetProgress) { it(12f) }
        compose.onNodeWithTag("criterion_loudness_meaning").assertTextContains("In your latest night, that was from 45 dB on.")
        compose.onNodeWithTag("criterion_likeness_meaning").assertDoesNotExist()
    }

    private fun sound(change: Float = 1f, start: Long = 100_000) =
        Sound(start, 1.2f, 18.9f, -60f, -55f, SoundMeasures(change, 4f, 0.4f, 0.8f), FloatArray(19) { 1f })

    @Test
    fun theLastSoundSaysHowItDidAndWhatIsMissing() {
        var last by mutableStateOf<Sound?>(null)
        var isOver by mutableStateOf(false)
        compose.setContent { MyApplicationTheme { LastSoundCard(last, isOver, DetectionConfig(), roomDb = 31.4f) } }
        compose.onNodeWithText("Nothing has stood out from the room yet.").assertExists()

        last = sound()
        compose.onNodeWithTag("criterion_result_loudness").assertTextContains("Loudness: 49\u00a0dB, 18\u00a0dB above the room (31\u00a0dB)")
            .assertTextContains("Needs at least 7 dB above the room").assertContentDescriptionEquals("Met")
        compose.onNodeWithTag("criterion_result_repetition").assertTextContains("Repetition: 1 in a row")
            .assertTextContains("Needs at least 3 in a row").assertContentDescriptionEquals("Not met")
        compose.onNodeWithText("Could be a snore. It counts with 2 more like it, each within 10 s.").assertExists()
        isOver = true
        compose.onNodeWithText("Could have been a snore, but no similar sound came within 10 s.").assertExists()

        // Ticks and text always say the same
        last = sound().apply { alike = 3 }
        for (criterion in listOf("loudness", "likeness", "repetition")) compose.onNodeWithTag("criterion_result_$criterion").assertContentDescriptionEquals("Met")
        compose.onNodeWithText("Counted as a snore.").assertExists()
        last = sound(change = 9f)
        compose.onNodeWithTag("criterion_result_likeness").assertContentDescriptionEquals("Not met")
        compose.onNodeWithText("Not a snore: changes too much", substring = true).assertExists()
    }

    @Test
    fun aValueJustBelowItsLimitNeverLooksAsIfItWasReached() {
        val resources = RuntimeEnvironment.getApplication().resources
        assertEquals("6 dB above the room", Criterion.LOUDNESS.format(resources, 6.96f))
        assertEquals("54%", Criterion.LIKENESS.format(resources, 54.9f))
        assertEquals("Single sounds count", Criterion.REPETITION.formatLimit(resources, 1f))
        assertEquals("At least 3 in a row", Criterion.REPETITION.formatLimit(resources, 3f))
    }

    @Test
    fun anEventShowsItsGradeAndTheNumbersOnlyOnRequest() {
        val event = SnoreEvent(1, 0, 6.0, maxDb = 52f, peakDb = 58f, aboveRoomDb = 21f, likeness = 83f, snoreCount = 2)
        compose.setContent {
            MyApplicationTheme {
                SnoreEventCard(
                    event = event, intensity = SnoreIntensity(IntensityGrade.STRONG, 21f), sound = null, isPlaying = false,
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
