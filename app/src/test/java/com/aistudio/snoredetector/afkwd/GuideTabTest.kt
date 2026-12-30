package com.aistudio.snoredetector.afkwd

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.aistudio.snoredetector.afkwd.ui.GuideTab
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuideTabTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun testGuideTabRendersSuccessfully() {
        composeTestRule.setContent {
            MyApplicationTheme {
                GuideTab()
            }
        }

        // Verify Guide Tab root and hero header are present
        composeTestRule.onNodeWithTag("guide_tab").assertIsDisplayed()
        composeTestRule.onNodeWithText("How to use Snore Detector").assertIsDisplayed()
        composeTestRule.onNodeWithText("First steps").assertIsDisplayed()
        // The first section is open, the others only show their titles
        composeTestRule.onNodeWithTag("guide_section_0_details").assertExists()
        composeTestRule.onNodeWithTag("guide_section_1_details").assertDoesNotExist()
        composeTestRule.onNodeWithTag("guide_tab").performScrollToNode(hasTestTag("guide_section_1_toggle"))
        composeTestRule.onNodeWithTag("guide_section_1_toggle").performClick()
        composeTestRule.onNodeWithTag("guide_section_1_details").assertExists()
        composeTestRule.onNodeWithTag("guide_section_1_toggle").performClick()
        composeTestRule.onNodeWithTag("guide_section_2_toggle").performClick()
        composeTestRule.onNodeWithTag("guide_tab").performScrollToNode(hasTestTag("guide_section_3_toggle"))
        composeTestRule.onNodeWithTag("episode_picture").assertExists()
        composeTestRule.onNodeWithText("After 30 seconds without a snore", substring = true).assertExists()
        composeTestRule.onNodeWithTag("guide_section_3_toggle").performClick()
        composeTestRule.onNodeWithTag("guide_tab").performScrollToNode(hasTestTag("guide_section_4_toggle"))
        composeTestRule.onNodeWithText("which your browser loads once", substring = true).assertExists()
        composeTestRule.onNodeWithTag("guide_tab").performScrollToNode(hasTestTag("guide_section_6_toggle"))
        composeTestRule.onNodeWithTag("guide_section_6_toggle").performClick()
        composeTestRule.onNodeWithTag("guide_tab").performScrollToNode(hasTestTag("guide_section_7_toggle"))
        composeTestRule.onNodeWithTag("decibel_picture").assertExists()
    }
}
