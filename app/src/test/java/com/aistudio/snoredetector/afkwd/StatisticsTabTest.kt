package com.aistudio.snoredetector.afkwd

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.ui.StatisticsContent
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StatisticsTabTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val utc = TimeZone.getTimeZone("UTC")
    private val today = 20_000L

    private fun night(daysAgo: Long, monitoredMinutes: Double, snoreMinutes: Double = 60.0, backfilled: Boolean = false): MonitoringSession {
        val start = NightStats.epochDayToUtcMillis(today - daysAgo) + 22 * 3_600_000L
        return MonitoringSession(
            startTime = start,
            endTime = start + 60_000L,
            monitoredMinutes = monitoredMinutes,
            snoreEventCount = 120,
            totalSnoreMinutes = snoreMinutes,
            longestEpisodeSeconds = 150.0,
            avgPeakDb = 65f,
            maxPeakDb = 72f,
            backgroundDb = 50f,
            isBackfilled = backfilled
        )
    }

    private fun show(nights: List<NightSummary>, onExport: () -> Unit = {}) {
        composeTestRule.setContent {
            MyApplicationTheme {
                StatisticsContent(allNights = nights, today = today, onExportCsv = onExport)
            }
        }
    }

    private fun chartsNights(count: Int) = SemanticsMatcher("charts $count nights") { node ->
        node.config[SemanticsProperties.ContentDescription].single().contains(": $count night")
    }

    @Test
    fun showsLastNightScoreAndDisclaimer() {
        show(NightStats.summarize(listOf(night(1, 480.0)), utc))

        composeTestRule.onNodeWithTag("last_night_score").assertTextEquals("12")
        composeTestRule.onNodeWithText("1 h of 8 h").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("It is not a medical diagnosis and cannot detect sleep apnea", substring = true)
            .assertExists()
    }

    @Test
    fun theCalculationOpensWithTheNumbersOfTheNight() {
        show(NightStats.summarize(listOf(night(1, 480.0)), utc))

        composeTestRule.onNodeWithTag("score_calculation").assertDoesNotExist()
        composeTestRule.onNodeWithTag("score_calculation_button").performScrollTo().performClick()
        composeTestRule.onNodeWithText("in percent. Here: 12.5%.", substring = true).assertExists()
    }

    @Test
    fun shortNightIsMarkedAndOnlyChartedOnRequest() {
        val nights = NightStats.summarize(listOf(night(2, 480.0), night(1, 30.0)), utc)
        show(nights)

        composeTestRule.onNodeWithTag("score_trend_chart")
            .assert(chartsNights(1))
        // Once on the last-night card and once in the list of recent nights
        assertEquals(2, composeTestRule.onAllNodes(hasText("Too short for a reliable score")).fetchSemanticsNodes().size)

        composeTestRule.onNodeWithTag("include_short_nights").performScrollTo().performClick()

        composeTestRule.onNodeWithTag("score_trend_chart")
            .assert(chartsNights(2))
    }

    @Test
    fun periodChipNarrowsTheChart() {
        show(NightStats.summarize(listOf(night(20, 480.0), night(1, 480.0)), utc))

        composeTestRule.onNodeWithTag("score_trend_chart")
            .assert(chartsNights(2))

        // The chips sit in their own horizontal scroller, so bring them on screen through the page
        composeTestRule.onNodeWithTag("score_trend_chart").performScrollTo()
        composeTestRule.onNodeWithText("Week").performClick()

        composeTestRule.onNodeWithTag("score_trend_chart")
            .assert(chartsNights(1))
    }

    /** @param isHeard whether the network has heard it, or null with Classic */
    private fun listened(daysAgo: Long, isHeard: Boolean?, tags: String? = null) = night(daysAgo, 480.0).copy(
        detectionSettings = DetectionConfig(listener = if (isHeard == null) Listener.CLASSIC else Listener.TOGETHER).toSnapshot(), isHeardByNetwork = isHeard == true, tags = tags
    )

    private fun hints() = composeTestRule.onAllNodes(hasTestTag("judged_by_classic")).fetchSemanticsNodes().size
    private fun assertHintIn(card: String?, text: String = "") {
        for (other in listOf("score_card", "comparison_card", "tag_comparison_card")) {
            composeTestRule.onAllNodes(hasTestTag("judged_by_classic") and hasAnyAncestor(hasTestTag(other))).assertCountEquals(if (other == card) 1 else 0)
        }
        if (card != null) composeTestRule.onNodeWithText(text).assertExists()
    }

    /** All nights stay in, but whoever compares them has to know that they were not measured alike. */
    @Test
    fun aHintSaysThatSomeNightsWereJudgedByClassic() {
        show(NightStats.summarize((1L..6L).map { listened(it, isHeard = true) } + (7L..9L).map { listened(it, isHeard = false) }, utc))
        assertHintIn("score_card", "3 of 9 nights were judged by Classic alone. It can find less snoring, so a change can also come from that.")
        composeTestRule.onNodeWithTag("score_trend_chart").assert(chartsNights(9))
        composeTestRule.onNodeWithText("Week").performScrollTo().performClick()
        assertHintIn("comparison_card", "3 of 9 nights were judged by Classic alone. It can find less snoring, so a change can also come from that.")
    }

    @Test
    fun aHintForTagsUsesAllNights() {
        show(NightStats.summarize(listOf(listened(1, isHeard = true, tags = "Alcohol"), listened(2, isHeard = true), listened(200, isHeard = false)), utc))
        assertHintIn("tag_comparison_card", "1 of 3 nights was judged by Classic alone. It can find less snoring, so a change can also come from that.")
    }

    @Test
    fun nightsThatWereJudgedAlikeNeedNoHint() {
        for (isHeard in listOf(true, false, null)) assertEquals("$isHeard", 0, NightStats.judgedDifferently(NightStats.summarize((1L..5L).map { listened(it, isHeard) }, utc)))
        show(NightStats.summarize((1L..5L).map { listened(it, isHeard = null) } + listened(6, isHeard = false), utc))
        assertEquals("With Classic, it makes no difference", 0, hints())
    }

    @Test
    fun comparisonSaysWhetherItGotBetter() {
        show(
            NightStats.summarize(
                listOf(night(40, 480.0, snoreMinutes = 120.0), night(1, 480.0, snoreMinutes = 60.0)),
                utc
            )
        )

        // Scores: 23 before (25% of the night, 15 dB above the room), 12 after
        composeTestRule.onNodeWithTag("score_change").performScrollTo().assertTextEquals("11 points better")
        // The period above the chart is the one that is compared
        composeTestRule.onNodeWithText("Week").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("score_change").assertDoesNotExist()
        composeTestRule.onNodeWithText("There are no nights from the 7 days before to compare with.").assertExists()
    }

    @Test
    fun backfilledNightExplainsWhyThereIsNoScore() {
        show(NightStats.summarize(listOf(night(1, 0.0, backfilled = true)), utc))

        composeTestRule.onNodeWithTag("last_night_score").assertTextEquals("–")
        assertEquals(
            2,
            composeTestRule.onAllNodes(hasText("No score, because the monitored time was not recorded")).fetchSemanticsNodes().size
        )
        composeTestRule.onNodeWithTag("score_calculation_button").assertDoesNotExist()
    }

    @Test
    fun emptyHistoryShowsAHintInsteadOfCharts() {
        show(emptyList())

        composeTestRule.onNodeWithText("No nights yet", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("score_trend_chart").assertDoesNotExist()
    }

    @Test
    fun exportButtonCallsBack() {
        var exported = 0
        show(NightStats.summarize(listOf(night(1, 480.0)), utc)) { exported++ }

        composeTestRule.onNodeWithText("Export all nights as a table (.csv)").performScrollTo().performClick()

        assertEquals(1, exported)
    }
}
