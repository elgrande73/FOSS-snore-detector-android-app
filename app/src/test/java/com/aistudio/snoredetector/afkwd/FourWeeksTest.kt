package com.aistudio.snoredetector.afkwd

import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.ui.StatisticsContent
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.TimeZone
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What somebody sees who measures every second night for four weeks: a week with heavy snoring, one with
 * medium, one with almost none and one with medium again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h2400dp-420dpi")
class FourWeeksTest {
    @get:Rule
    val compose = createComposeRule()

    private val utc = TimeZone.getTimeZone("UTC")
    private val today = 20_700L

    /** @param daysAgo of the evening on which the night began */
    private fun night(daysAgo: Int, percent: Double, aboveRoom: Double, hours: Double): MonitoringSession {
        val start = NightStats.epochDayToUtcMillis(today - daysAgo) + 22 * 3_600_000L + 30 * 60_000L
        return MonitoringSession(
            id = 100L - daysAgo, startTime = start, endTime = start + (hours * 3_600_000).toLong(), monitoredMinutes = hours * 60,
            snoreEventCount = (percent * 1.2).toInt() + if (percent > 0) 1 else 0, totalSnoreMinutes = hours * 60 * percent / 100, longestEpisodeSeconds = 60.0 + 20 * percent,
            avgPeakDb = 31f + aboveRoom.toFloat(), maxPeakDb = 40f + aboveRoom.toFloat(), backgroundDb = 31f, aboveRoomDb = aboveRoom.toFloat(),
            appVersion = "2.0.0", detectionSettings = DetectionConfig().toSnapshot()
        )
    }

    /** The first night 27 days ago, the last one yesterday. */
    private val sessions = Random(3).let { random ->
        (0 until 14).map { n ->
            val daysAgo = 27 - 2 * n
            val (percent, aboveRoom) = when ((27 - daysAgo) / 7) {
                0 -> random.nextDouble(38.0, 58.0) to random.nextDouble(19.0, 25.0)
                2 -> random.nextDouble(0.0, 0.9) to random.nextDouble(8.0, 11.0)
                else -> random.nextDouble(10.0, 20.0) to random.nextDouble(13.0, 17.0)
            }
            night(daysAgo, percent, aboveRoom, hours = random.nextDouble(6.5, 8.5))
        }
    }
    private val nights: List<NightSummary> = NightStats.summarize(sessions, utc)
    private fun week(night: NightSummary) = (night.epochDay - (today - 27)) / 7

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onNode(isRoot()).captureRoboImage("$it/weeks-$name.png") }
    }

    private fun scores(week: Long) = nights.filter { week(it) == week }.map { it.score!! }

    @Test
    fun everyWeekIsWhereOneWouldExpectIt() {
        val (heavy, medium, none, again) = listOf(scores(0), scores(1), scores(2), scores(3))
        assertTrue("$heavy, $medium, $none, $again", heavy.min() > 2 * medium.max() && medium.min() > 5 + none.max() && again.min() > 5 + none.max())
        assertTrue("Heavy snoring is high, but one night still differs from the other: $heavy", heavy.min() > 50 && heavy.max() < 100 && heavy.distinct().size > 2)
        assertTrue("Almost nothing is almost zero: $none", none.max() <= 1)
        assertEquals("The same kind of week has the same scores", medium.average(), again.average(), 5.0)
    }

    @Test
    fun theLineIsWhereTheNightsAre() {
        val average = NightStats.movingAverage(nights)
        for ((night, point) in nights.zip(average)) {
            // At the border between two weeks it lies between them
            val around = nights.filter { it.epochDay in night.epochDay - 3..night.epochDay + 3 }.map { it.score!! }
            assertTrue("Day ${night.epochDay - today}: ${point.value} for $around", point.value in around.min() - 0.01..around.max() + 0.01)
        }
        val inTheMiddle = average.filter { (it.epochDay - (today - 27)) % 7 in 2..4 }.groupBy { (it.epochDay - (today - 27)) / 7 }
        assertTrue("$inTheMiddle", inTheMiddle.getValue(0).all { it.value > 50 } && inTheMiddle.getValue(2).all { it.value < 8 } && inTheMiddle.getValue(3).all { it.value > 10 })
    }

    @Test
    fun theChartAndTheComparisonTellTheStory() {
        compose.setContent { MyApplicationTheme { Surface { StatisticsContent(allNights = nights, today = today, onExportCsv = {}) } } }
        fun choose(period: String) {
            compose.onNode(hasText(period)).performScrollTo().performClick()
            compose.waitForIdle()
            screenshot(period)
        }
        choose("Month")
        compose.onNode(hasText("Last 30 days")).assertExists()
        compose.onNode(hasText("There are no nights from the 30 days before to compare with.")).assertExists()
        choose("Week")
        val worse = compose.onNodeWithTag("score_change").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        assertTrue("After a week with almost no snoring: $worse", worse.endsWith("points worse"))
        choose("3 months")
        choose("Year")
    }
}
