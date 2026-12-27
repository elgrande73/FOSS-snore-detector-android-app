package com.aistudio.snoredetector.afkwd

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import com.aistudio.snoredetector.afkwd.ui.ThresholdCard
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class ThresholdAndDetailsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private var value by mutableFloatStateOf(0.15f)

    private fun showPitch(higherIsStricter: Boolean) = compose.setContent {
        MyApplicationTheme {
            ThresholdCard(
                title = "Pitch", purpose = "How deep.", details = "More to know.", value = value, default = 0.15f,
                onValueChange = { value = it }, valueRange = 0.05f..0.35f, valueText = { "%.2f".format(Locale.US, it) },
                testTag = "card", higherIsStricter = higherIsStricter
            )
        }
    }

    private fun slideTo(position: Float) = compose.onNodeWithTag("card_slider")
        .performSemanticsAction(SemanticsActions.SetProgress) { it(position) }

    @Test
    fun rightIsStricterForAMaximumToo() {
        showPitch(higherIsStricter = false)
        compose.onNodeWithText("Default").assertExists()
        slideTo(0.35f)
        assertEquals(0.05f, value, 0.0001f)
        compose.onNodeWithText("Stricter than default").assertExists()
        slideTo(0.05f)
        assertEquals(0.35f, value, 0.0001f)
        compose.onNodeWithText("More sensitive than default").assertExists()
    }

    @Test
    fun rightIsStricterForAMinimum() {
        showPitch(higherIsStricter = true)
        slideTo(0.35f)
        assertEquals(0.35f, value, 0.0001f)
        compose.onNodeWithText("Stricter than default").assertExists()
    }

    @Test
    fun theInformationOpensOnRequest() {
        showPitch(higherIsStricter = true)
        compose.onNodeWithTag("card_details").assertDoesNotExist()
        compose.onNodeWithTag("card_info").performClick()
        compose.onNodeWithTag("card_details").assertExists()
        compose.onNodeWithTag("card_info").performClick()
        compose.onNodeWithTag("card_details").assertDoesNotExist()
    }

    @Test
    fun anEventShowsItsGradeAndTheNumbersOnlyOnRequest() {
        val event = SnoreEvent(1, 0, 6.0, 60f, 0.002f, 0.1f, 0.03f, 0.43f)
        compose.setContent {
            MyApplicationTheme {
                SnoreEventCard(
                    event = event, isPlaying = false, onPlayClick = {}, onDeleteClick = {},
                    dateFormatter = SimpleDateFormat("HH:mm", Locale.US), intensity = SnoreIntensity(IntensityGrade.STRONG, 24f)
                )
            }
        }
        compose.onNodeWithTag("intensity_1").assertContentDescriptionEquals("Intensity: Strong, 3 of 4")
        compose.onNodeWithText("Share of deep sound").assertDoesNotExist()
        compose.onNodeWithTag("event_details_1").performClick()
        compose.onNodeWithText("Share of deep sound").assertExists()
        compose.onNodeWithText("43%").assertExists()
        compose.onNodeWithText("24 dB").assertExists()
    }
}
