package com.aistudio.snoredetector.afkwd

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.aistudio.snoredetector.afkwd.ui.SettingsSectionHeader
import com.aistudio.snoredetector.afkwd.ui.SwitchRow
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Regression tests for #10: on a 360dp-wide screen with a large font, a badge sharing a row with
 * a title got squeezed into a narrow column, one word or letter per line, and the card grew tall.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class SettingsNarrowLayoutTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun setLargeFontContent(content: @Composable () -> Unit) {
        composeTestRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                MyApplicationTheme { content() }
            }
        }
    }

    private fun assertNotSqueezed(text: String) {
        val bounds = composeTestRule.onNodeWithText(text).getUnclippedBoundsInRoot()
        assertTrue("\"$text\" squeezed: ${bounds.width} x ${bounds.height}", bounds.width > bounds.height)
    }

    @Test
    fun sectionHeaderIsNotSqueezed() {
        setLargeFontContent {
            SettingsSectionHeader(
                title = "Appearance, keyboard and automation",
                state = "Alerts on, stops at 07:00",
                icon = Icons.Default.Settings,
                expanded = false,
                onToggle = {},
                testTag = "header"
            )
        }

        assertNotSqueezed("Alerts on, stops at 07:00")
        val height = composeTestRule.onNodeWithTag("header").getUnclippedBoundsInRoot().height
        assertTrue("Header unexpectedly tall: $height", height < 200.dp)
    }

    @Test
    fun switchTitleIsNotSqueezed() {
        setLargeFontContent {
            SwitchRow("Pause while media plays", "Goes on by itself afterwards.", checked = true, onCheckedChange = {}, testTag = "switch")
        }

        assertNotSqueezed("Pause while media plays")
    }
}
