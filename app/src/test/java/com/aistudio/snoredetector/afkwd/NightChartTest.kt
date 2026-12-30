package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.activity.viewModels
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.HistoryView
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer

/** One night, one chart: whatever is in it can be selected, and what can be done with it is right below. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class NightChartTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun launch() {
        clear()
        AppTestData.grantPermissions()
        AppTestData.seed(view = HistoryView.CHART)
        // Nothing ends by itself
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000_000_000, 0) }
    }

    @After
    fun close() {
        scenario.close()
        clear()
    }

    private fun clear() {
        AppTestData.resetDatabase()
        SessionRecordingStore.deleteAll(SessionRecordingStore.directory(app))
    }

    private fun open() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("play_loudest_button")
    }

    private fun openHistory() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("night_charts")
        waitFor("play_loudest_button")
    }

    private fun toggle(night: HistoryNight) = "toggle_night_${night.sessions.first().startMillis}"

    private fun waitFor(tag: String) = compose.waitUntil(15_000) { exists(tag) }
    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario.onActivity { model = it.viewModels<SnoreViewModel>().value }
            return model
        }
    private val night: HistoryNight get() = model.history.value!!.nights.first()
    private val episodes get() = night.entries.filterIsInstance<NightEntry.Snoring>()
    private val start get() = night.entries.first().startMillis
    private val length get() = night.entries.last().endMillis - start

    private fun text(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString().replace(Regex("[\u202f\u00a0]"), " ")
    /** What it was and how long. The line below it says what was heard instead of snoring. */
    private val section get() = text("section_text").substringBefore('\n')

    private fun press(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** With a finger that is [off] dp beside [millis]. */
    private fun tap(millis: Long, off: Float = 0f) {
        compose.onNodeWithTag("night_chart").performScrollTo().performTouchInput { click(Offset((width * ((millis - start).toFloat() / length) + off * density).coerceIn(0f, width - 1f), centerY)) }
        compose.waitForIdle()
    }

    private fun listen(seconds: Long) {
        ShadowLooper.idleMainLooper(seconds, TimeUnit.SECONDS)
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/chart-$name.png") }
    }

    @Test
    fun aTapSelectsTheEpisodeNextToItOrWhatIsThere() {
        open()
        assertTrue("At first the first snoring: $section", section.startsWith("Snoring, ") && section.endsWith(", 2 min 4 s"))
        // Episodes are thinner than a dp here
        tap(episodes[3].startMillis, off = 8f)
        assertTrue(section, section.startsWith("Snoring, ") && section.endsWith(", 4 s"))
        compose.onNodeWithTag("play_night_button").assertIsEnabled()

        // Where there is room, what was tapped is meant
        tap(episodes.last().endMillis + 20 * 60_000)
        assertEquals("No snoring, 1 h, not recorded\nUnlike a snore", text("section_text"))
        compose.onNodeWithTag("play_night_button").assertIsNotEnabled()
        assertTrue(exists("delete_section_button"))
        assertFalse("There is nothing to save", exists("save_section_button"))
        screenshot("no-snoring")

        val gap = night.entries.filterIsInstance<NightEntry.NotMonitored>().single()
        tap((gap.startMillis + gap.endMillis) / 2)
        assertEquals("Not monitored, 1 h 35 min (paused for media)", section)
        assertFalse("Nothing is known about it that could be deleted", exists("delete_section_button"))
        screenshot("not-monitored")
        press("keep_listening_button")
        assertFalse(model.pausesForMedia.value)

        // The third one has no recording
        tap(episodes[2].startMillis)
        assertTrue(section, section.startsWith("Snoring, ") && section.endsWith(", 44 s, not recorded"))
        assertFalse(exists("share_section_button"))
        assertTrue(exists("delete_section_button"))
        assertFalse("Selecting is not playing", model.isPlaying.value)
    }

    @Test
    fun theArrowsLeadToEveryEpisodeAndTheKeysToEverySection() {
        open()
        compose.onNodeWithTag("previous_episode_button").assertIsNotEnabled()
        for (episode in episodes.drop(1)) {
            press("next_episode_button")
            assertEquals(episode, night.entryAt(model.playPosition.value!!))
        }
        compose.onNodeWithTag("next_episode_button").assertIsNotEnabled()
        press("previous_episode_button")
        assertEquals(episodes[6], night.entryAt(model.playPosition.value!!))

        compose.onNodeWithTag("night_chart").performScrollTo().requestFocus()
        val from = night.entries.indexOf(episodes[6])
        for (step in 1..3) {
            compose.onNodeWithTag("night_chart").performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitForIdle()
            assertEquals(night.entries[from + step], night.entryAt(model.playPosition.value!!))
        }
        screenshot("focus")
        compose.onNodeWithTag("night_chart").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        assertEquals(night.entries[from + 2], night.entryAt(model.playPosition.value!!))
        val chart = compose.onNodeWithTag("night_chart").fetchSemanticsNode().config
        assertEquals("What a screen reader says", listOf("Chart of the night"), chart[SemanticsProperties.ContentDescription])
        assertTrue(chart[SemanticsProperties.StateDescription], "Snoring, " in chart[SemanticsProperties.StateDescription])
    }

    /** Whoever looks for something to delete wants to go through all time without snoring. */
    @Test
    fun theArrowsStayWithTheKindThatIsSelected() {
        open()
        fun selected() = night.entryAt(model.playPosition.value!!)
        val quiet = night.entries.filterIsInstance<NightEntry.Quiet>()
        compose.onNodeWithTag("legend_snoring").performScrollTo().assertIsSelected()
        press("legend_quiet")
        compose.onNodeWithTag("legend_quiet").assertIsSelected()
        assertEquals("The one after the selected episode", quiet[1], selected())
        for (entry in quiet.drop(2)) {
            press("next_episode_button")
            assertEquals(entry, selected())
        }
        compose.onNodeWithTag("next_episode_button").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Previous time without snoring").assertExists()
        screenshot("quiet-selected")
        press("legend_not_monitored")
        assertTrue(selected() is NightEntry.NotMonitored)
        assertFalse("There is only one", exists("next_episode_button"))
        press("legend_snoring")
        assertEquals("After the last one, back to it", episodes.last(), selected())
    }

    /** What is between the borders, from the times below the chart. */
    private val part: LongRange get() {
        val (from, until) = text("part_title").split(" – ").map { time -> SimpleDateFormat("h:mm:ss a", Locale.US).parse(time)!!.time }
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).run { parse(format(Date(start)))!!.time }
        val offset = TimeZone.getDefault().getOffset(0)
        return day + from + offset..day + until + offset
    }

    /** Drags what is at [from] to [to], both between 0 and 1. */
    private fun drag(from: Float, to: Float) {
        compose.onNodeWithTag("night_chart").performScrollTo().performTouchInput { swipe(Offset(width * from, centerY), Offset(width * to, centerY), durationMillis = 800) }
        compose.waitForIdle()
    }

    @Test
    fun aPartIsMarkedByItsBorders() {
        open()
        tap(episodes[0].startMillis)
        press("mark_part_button")
        val episode = episodes[0].event
        assertEquals("At first the selected episode", episode.timestamp / 1000..episode.endMillis / 1000, part.first / 1000..part.last / 1000)
        assertEquals("Marked part, 2 min 4 s", text("part_text"))
        // The chart shows twice as much, so the borders are at a quarter and at three quarters of it
        screenshot("marked")
        val before = part
        drag(0.25f, 0.5f)
        assertEquals("The first border went to the middle", before.first + 62_000L, part.first.toDouble().toLong(), 3_000)
        assertEquals(before.last, part.last)
        drag(0.76f, 0.95f)
        assertEquals("And the second one further out", before.last + 47_000L, part.last, 3_000)
        val dragged = part
        press("start_later_button")
        repeat(2) { press("end_earlier_button") }
        assertEquals("Exactly to the second", dragged.first + 1_000..dragged.last - 2_000, part)
        drag(0.95f, 0.1f)
        assertEquals("They never change their places", 1_000L, part.last - part.first)

        press("mark_all_button")
        assertEquals(night.range, part)
        assertFalse(exists("mark_all_button"))
        press("stop_marking_button")
        assertFalse(exists("selected_part"))
        assertTrue(exists("selected_section"))
    }

    private fun assertEquals(message: String, expected: Long, actual: Long, within: Long) = assertTrue("$message: $actual instead of $expected", abs(actual - expected) <= within)

    @Test
    fun onlyTheMarkedPartIsHeardSavedAndDeleted() {
        val folder = SessionRecordingStore.directory(app)
        val from = 1_790_000_000_000L - 24 * HOUR
        for (at in from until from + 8 * HOUR step 1_200_000L) PcmFile(SessionRecordingStore.newRecording(folder, from), "$at-1200000").write(ShortArray(1600))
        open()
        val quiet = night.entries.last()
        tap((quiet.startMillis + quiet.endMillis) / 2)
        press("mark_part_button")
        // It goes on to the end of the night, so its first border is in the middle
        drag(0.5f, 0.7f)
        repeat(3) { press("end_earlier_button") }
        val marked = part
        // The line is outside of it, so it is heard from the first border on
        scenario.onActivity { model.movePlayLine(marked.first - 60_000) }
        compose.waitForIdle()
        press("play_night_button")
        assertEquals("", marked.first, model.playPosition.value!!, 3_000)
        listen(5)
        assertTrue(text("part_text"), text("part_text").startsWith("Marked part, 0:0"))
        press("play_night_button")
        assertFalse(model.isPlaying.value)
        // Inside of it, it goes on from the line
        scenario.onActivity { model.movePlayLine(marked.last - 10_000) }
        compose.waitForIdle()
        press("play_night_button")
        listen(15)
        assertFalse("And only up to the second border: ${model.playPosition.value!! - marked.last}", model.isPlaying.value)
        assertEquals("", marked.last, model.playPosition.value!!, 1_500)

        press("save_part_button")
        scenario.onActivity { activity ->
            val name = shadowOf(activity).nextStartedActivityForResult.intent.getStringExtra(Intent.EXTRA_TITLE)!!
            assertEquals("SnoreDetector_${SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(marked.first))}_Part.wav", name)
        }
        press("delete_part_button")
        assertFalse("It can hold anything", exists("delete_false_alarm"))
        screenshot("delete-part")
        press("delete_entry")
        compose.waitUntil(10_000) { night.entries.any { it is NightEntry.NotMonitored && it.reason == Gap.DELETED } }
        compose.waitForIdle()
        assertFalse("The borders are gone with it", exists("selected_part"))
        assertTrue(section, section.startsWith("Not monitored, ") && section.endsWith(" (deleted)"))
        val (before, deleted, after) = night.entries.takeLast(3)
        assertEquals("With the three seconds at its end", listOf(quiet.startMillis, quiet.endMillis), listOf(before.startMillis, after.endMillis))
        assertEquals("", marked.first, deleted.startMillis, 1_000)
        assertEquals("", marked.last, deleted.endMillis, 1_000)
        assertTrue("What is next to it stays", before is NightEntry.Quiet && after is NightEntry.Quiet && before.sound != null && after.sound != null)
    }

    @Test
    fun theBordersStayWhenThePhoneIsTurnedAndGoWithBack() {
        open()
        tap(episodes[1].startMillis)
        press("mark_part_button")
        press("start_later_button")
        val marked = part
        scenario.recreate()
        waitFor("selected_part")
        assertEquals(marked, part)
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(exists("selected_part"))
        assertTrue("The app is still open", exists("night_chart"))
    }

    @Test
    fun theSelectedEpisodeIsHeardAndThenTheNextOne() {
        open()
        tap(episodes[4].startMillis)
        press("play_night_button")
        listen(10)
        assertTrue("$section, not ${model.playPosition.value}", section.endsWith(", 0:09 of 2:04") || section.endsWith(", 0:08 of 2:04"))
        screenshot("playing")
        // Only recorded ones, as long as something is playing
        press("next_episode_button")
        assertEquals(episodes[6], night.entryAt(model.playPosition.value!!))
        assertTrue(model.isPlaying.value)
        // Nothing can be heard there, so it is silent
        tap(night.entries.last().endMillis - 30 * 60_000)
        assertTrue(section, section.startsWith("No snoring"))
        assertFalse(model.isPlaying.value)
        // At its end, an episode starts again
        scenario.onActivity { model.movePlayLine(episodes[0].event.endMillis + 1_000) }
        press("play_night_button")
        assertTrue(abs(model.playPosition.value!! - episodes[0].startMillis) < 2_500)
        scenario.onActivity { for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) it.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_SPACE)) }
        assertFalse(model.isPlaying.value)
    }

    @Test
    fun withAWholeNightTheTimeWithoutSnoringIsHeardToo() {
        val start = 1_790_000_000_000L - 24 * HOUR
        val folder = SessionRecordingStore.directory(app)
        for (part in start until start + 8 * HOUR step 1_200_000L) PcmFile(SessionRecordingStore.newRecording(folder, start), "$part-1200000").write(ShortArray(1600))
        open()
        val quiet = night.entries.last()
        val at = (quiet.startMillis + quiet.endMillis) / 2
        tap(at)
        assertTrue(section, section.startsWith("No snoring, 4") && section.endsWith(" of 1:25:00"))
        // It can be shared, saved and deleted like an episode
        assertTrue(exists("share_section_button"))
        assertTrue(exists("delete_section_button"))
        screenshot("whole-night-quiet")
        press("save_section_button")
        scenario.onActivity { activity ->
            val name = shadowOf(activity).nextStartedActivityForResult.intent.getStringExtra(Intent.EXTRA_TITLE)!!
            assertTrue(name, name.endsWith("_NoSnoring.wav"))
        }
        press("play_night_button")
        assertTrue(abs(model.playPosition.value!! - at) < 3 * 60_000)
        assertTrue(model.isPlaying.value)
        press("legend_snoring")
        press("previous_episode_button")
        assertEquals("Back to the last but one", episodes[6], night.entryAt(model.playPosition.value!!))
        listen(60)
        assertTrue("It goes on after the episode", night.entryAt(model.playPosition.value!!) is NightEntry.Quiet)
        assertTrue(model.isPlaying.value)
    }

    @Test
    fun aFalseAlarmBecomesTimeWithoutSnoring() {
        open()
        tap(episodes[1].startMillis)
        val before = night.monitoredSeconds
        press("delete_section_button")
        screenshot("delete")
        press("delete_false_alarm")
        compose.waitUntil(10_000) { night.events.size == 7 }
        compose.waitForIdle()
        assertTrue(section, section.startsWith("No snoring, ") && section.endsWith(" of 57:56"))
        assertEquals("The night is as long as before", before, night.monitoredSeconds, 0.0)
    }

    @Test
    fun whatIsDeletedIsNotMonitored() {
        open()
        tap(episodes[1].startMillis)
        val deleted = night.entries.single { it.startMillis == episodes[1].startMillis }
        press("delete_section_button")
        press("delete_entry")
        compose.waitUntil(10_000) { night.events.size == 7 }
        compose.waitForIdle()
        assertEquals("Not monitored, 1 min 24 s (deleted)", section)
        assertFalse(exists("delete_section_button"))
        screenshot("deleted")

        // The time without snoring after it, which was not recorded
        tap(deleted.endMillis + 10 * 60_000)
        press("delete_section_button")
        assertFalse(exists("delete_recording") || exists("delete_false_alarm"))
        press("delete_entry")
        compose.waitUntil(10_000) { night.entries.none { it.startMillis == deleted.endMillis } }
        compose.waitForIdle()
        assertTrue(section, section.startsWith("Not monitored, ") && section.endsWith(" (deleted)"))
        assertEquals("Next to each other, it is one time", 1, night.entries.count { it is NightEntry.NotMonitored && it.reason == Gap.DELETED })
    }

    @Test
    fun onlyTheRecordingOfAnEpisodeCanGo() {
        open()
        tap(episodes[1].startMillis)
        val before = night.sounds.size
        press("delete_section_button")
        press("delete_recording")
        compose.waitUntil(10_000) { night.sounds.size == before - 1 }
        compose.waitForIdle()
        assertTrue(section, section.startsWith("Snoring, ") && section.endsWith(", 1 min 24 s, not recorded"))
        compose.onNodeWithTag("play_night_button").assertIsNotEnabled()
        assertEquals(8, night.events.size)
    }

    /** For example on a broken memory card. That must not end the app, because monitoring can be going on. */
    @Test
    fun whatCannotBeDeletedStaysAndSaysSo() {
        val from = 1_790_000_000_000L - 24 * HOUR
        // Nothing can be read from it
        File(SessionRecordingStore.newRecording(SessionRecordingStore.directory(app), from), "$from-${8 * HOUR}.wav").mkdirs()
        open()
        val before = night.entries.map { it.startMillis..it.endMillis }
        tap(episodes[1].startMillis)
        press("delete_section_button")
        press("delete_entry")
        val problems = AppDatabase.getDatabase(app).errorLogDao().getAllLogs()
        compose.waitUntil(10_000) { runBlocking { problems.first() }.any { it.message == "Something could not be deleted. It is still there, so please try it again." } }
        compose.waitForIdle()
        assertEquals(before, night.entries.map { it.startMillis..it.endMillis })
    }

    @Test
    fun aDoubleTapLooksCloserAndTheTimelineShowsTheSelectedSection() {
        open()
        fun shown() = compose.onNodeWithTag("night_chart").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive.toLong()
        assertFalse(exists("whole_night_button"))
        compose.onNodeWithTag("night_chart").performScrollTo().performTouchInput { doubleClick(Offset(width * 0.25f, centerY)) }
        compose.waitForIdle()
        assertEquals(HOUR, shown())
        screenshot("closer")
        // The arrows bring what they lead to into the picture
        repeat(3) { press("next_episode_button") }
        assertEquals(HOUR, shown())
        assertTrue(compose.onNodeWithTag("night_chart").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current in 1f..HOUR - 1f)
        press("whole_night_button")
        assertEquals(length, shown())

        press("analyse_section_button")
        waitFor("chart_likeness")
        val focus = model.openedAnalysis.value!!.focus!!
        assertEquals(night.entryAt(model.playPosition.value!!).let { it.startMillis..it.endMillis }, focus)
    }

    @Test
    fun historyShowsTheSameChartAndTheOthersInSmall() {
        open()
        tap(episodes[4].startMillis)
        val onTheDashboard = section
        openHistory()
        assertEquals("It is the same night, with the same section", onTheDashboard, section)
        val nights = model.history.value!!.nights
        assertEquals(1, compose.onAllNodes(hasTestTag("night_chart")).fetchSemanticsNodes().size)
        screenshot("history")
        fun night(index: Int) = "night_${nights[index].sessions.first().startMillis}"
        for (index in 1..2) {
            compose.onNodeWithTag("night_charts").performScrollToNode(hasTestTag(night(index)))
            compose.onNode(hasTestTag("night_glance") and hasAnyAncestor(hasTestTag(night(index))), useUnmergedTree = true).assertExists("The others are small")
        }
        compose.onNodeWithTag("night_charts").performScrollToIndex(0)

        // An older night opens with a tap, and keys play what is in it as soon as the line is there
        press("play_night_button")
        assertEquals(episodes[4], night.entryAt(model.playPosition.value!!))
        compose.onNodeWithTag(toggle(nights[0])).performScrollTo().performClick()
        compose.onNodeWithTag(toggle(nights[1])).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("At first the first snoring", "Snoring, light, 2 min 4 s", section)
        assertTrue("Looking at another night doesn't stop it", model.isPlaying.value)
        press("play_night_button")
        assertEquals(nights[1].events.first(), (nights[1].entryAt(model.playPosition.value!!) as NightEntry.Snoring).event)
        press("analyse_section_button")
        waitFor("chart_likeness")
        press("analysis_back_button")
        waitFor("night_charts")
        assertTrue("Still at the night that was left", exists("play_night_button") && model.isPlaying.value)
    }

    @Test
    fun theListStaysAtTheSameNightAndIsWhereSeveralAreSelected() {
        open()
        openHistory()
        val nights = model.history.value!!.nights
        compose.onNodeWithTag(toggle(nights[0])).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("night_${nights[2].sessions.first().startMillis}").performScrollTo().performTouchInput { longClick(topCenter.copy(y = 30f)) }
        compose.waitForIdle()
        assertTrue("Several can only be selected in the list", exists("episode_list") && exists("exit_selection_button"))
        assertEquals(setOf(nights[2].sessions.single().recorded!!.id), model.selection.value!!.sessions)
        compose.onNodeWithTag("exit_selection_button").performClick()
        compose.waitForIdle()
        assertTrue("And back again", exists("night_charts"))

        compose.onNodeWithTag("view_list").performClick()
        waitFor("autoplay_button")
        assertEquals("It is kept for the next time", HistoryView.LIST, model.historyView.value)
        assertEquals("LIST", app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE).getString(HistoryView.KEY, null))
        compose.onNodeWithTag("view_chart").performClick()
        waitFor("night_charts")
        assertFalse("Only the list has them", exists("filter_all") || exists("autoplay_button"))
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
