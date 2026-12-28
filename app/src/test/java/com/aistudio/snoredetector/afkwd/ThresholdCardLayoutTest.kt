package com.aistudio.snoredetector.afkwd

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.aistudio.snoredetector.afkwd.ui.ThresholdCard
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Regression test for #10: on a 360 dp wide screen a squeezed label made the card a full screen tall. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class ThresholdCardLayoutTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun theCardStaysCompactWithLargeText() {
        composeTestRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                MyApplicationTheme {
                    ThresholdCard(
                        title = "Repetition",
                        purpose = "How often a similar sound has to come back within 30 seconds.",
                        details = "Snores follow the breath.",
                        value = 4f,
                        default = 4f,
                        onValueChange = {},
                        valueRange = 0f..8f,
                        valueText = { "At least ${it.toInt()} similar sounds" },
                        testTag = "card"
                    )
                }
            }
        }
        val height = composeTestRule.onNodeWithTag("card").getUnclippedBoundsInRoot().height
        assertTrue("Card unexpectedly tall: $height", height < 300.dp)
    }
}
