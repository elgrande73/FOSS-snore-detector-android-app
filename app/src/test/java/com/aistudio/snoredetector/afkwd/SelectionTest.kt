package com.aistudio.snoredetector.afkwd

import android.app.Application
import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.EntryFilter
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.HistoryFilter
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.soundBetween
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** Exactly what is ticked in History is deleted, and nothing else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h922dp-420dpi")
class SelectionTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db get() = AppDatabase.getDatabase(app)
    private val recordings = SessionRecordingStore.directory(app)
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var events: List<SnoreEvent>

    /** Three nights with eight episodes each. The last night has the ID 3 and the episodes 17 to 24. */
    @Before
    fun openHistory() {
        AppTestData.resetDatabase()
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.grantPermissions()
        AppTestData.seed()
        runBlocking {
            events = events()
            for (session in sessions()) PcmFile(SessionRecordingStore.newRecording(recordings, session.startTime), "${session.startTime}-1200000").write(ShortArray(1600))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        compose.waitUntil(15_000) { exists("episode_list") }
    }

    @After
    fun close() {
        running.value = null
        scenario.close()
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.resetDatabase()
    }

    private val running = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
    private fun events(): List<SnoreEvent> = runBlocking { db.snoreDao().getAllEvents().first() }
    private fun sessions(): List<MonitoringSession> = runBlocking { db.sessionDao().getAllSessionsOnce() }
    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun tap(tag: String) {
        if (!exists(tag)) compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
        // It can be there but behind the bar at the bottom. What is above the list can't scroll
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun startSelecting() {
        tap("history_menu_button")
        tap("multi_select_toggle_button")
    }

    private fun night(id: Long) = "select_night_${sessions().first { it.id == id }.startTime}"

    /** @return what it is about */
    private fun delete(choice: String = "delete_entry"): String {
        tap("delete_selected_button")
        val text = compose.onNodeWithTag("delete_subject").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        screenshot("dialog", isDialog = true)
        tap(choice)
        return text
    }

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) { condition() }

    private fun screenshot(name: String, isDialog: Boolean = false) {
        System.getenv("SCREENSHOTS")?.let { (if (isDialog) compose.onNode(isDialog()) else compose.onAllNodes(isRoot())[0]).captureRoboImage("$it/select-$name.png") }
    }

    @Test
    fun singleEntriesGoWithTheirRecordings() {
        startSelecting()
        compose.onNodeWithTag("delete_selected_button").assertIsNotEnabled()
        tap("event_checkbox_24")
        tap("event_checkbox_22")
        compose.onNode(hasText("2 selected")).assertExists()
        screenshot("episodes")
        assertEquals("2 entries", delete())
        waitUntil { events().size == 22 }
        assertEquals((events.map { it.id } - setOf(22, 24)).toSet(), events().map { it.id }.toSet())
        // Every third one has none
        for ((index, event) in events.sortedBy { it.id }.withIndex()) if (index % 8 % 3 != 2) assertEquals("${event.id}", event.id !in setOf(22, 24), hasRecording(event))
        assertFalse("The selection is over", exists("exit_selection_button"))

        // The night stays, with the values that are left
        val night = sessions().single { it.id == 3L }
        val left = events.filter { it.sessionId == 3L && it.id !in setOf(22, 24) }
        assertEquals(6, night.snoreEventCount)
        assertEquals(left.sumOf { it.durationSeconds } / 60, night.totalSnoreMinutes, 0.05)
        val deleted = events.filter { it.id in setOf(22, 24) }.sumOf { it.durationSeconds } / 60
        assertEquals("The time of the others counts nowhere", 385.0 - deleted, night.monitoredMinutes, 0.03)
        waitUntil { model().history.value!!.nights.first().entries.count { it is NightEntry.NotMonitored && it.reason == Gap.DELETED } == 2 }
        assertEquals(3, SessionRecordingStore.list(recordings).count { it.isWhole })
    }

    @Test
    fun onlyTheRecordingsOfAllSnoringCanGo() {
        tap("filter_snoring")
        startSelecting()
        tap("select_all_button")
        compose.onNode(hasText("24 selected")).assertExists()
        assertEquals("Not whole sessions, because nobody sees them here", "24 entries", delete("delete_recording"))
        waitUntil { events().none(::hasRecording) }
        assertEquals("The entries stay", events, events())
        assertEquals("And so do the nights", 3, sessions().size)
        waitUntil { model().history.value!!.sounds.isEmpty() }
    }

    @Test
    fun aFalseAlarmStaysAsTimeWithoutSnoring() {
        startSelecting()
        tap("event_checkbox_24")
        delete("delete_false_alarm")
        waitUntil { events().size == 23 }
        assertEquals(385.0, sessions().single { it.id == 3L }.monitoredMinutes, 0.001)
        assertTrue("Its recording is still there", hasRecording(events.single { it.id == 24 }) || 23 % 8 % 3 == 2)
    }

    private fun hasRecording(event: SnoreEvent) = SessionRecordingStore.list(recordings).any { !it.isWhole && listOf(it).soundBetween(event.timestamp, event.endMillis) != null }

    @Test
    fun aWholeSessionGoesWithEverythingThatBelongsToIt() {
        startSelecting()
        tap(night(3))
        // Eight episodes, what is between them, and one pause that can't be ticked
        compose.onNode(hasText("18 selected")).assertExists()
        tap("toggle_night_${sessions().first { it.id == 2L }.startTime}")
        tap("event_checkbox_16")
        screenshot("session")
        assertEquals("1 entry and 1 whole session", delete())
        waitUntil { sessions().size == 2 && events().size == 15 }
        assertEquals((1..15).toSet(), events().map { it.id }.toSet())
        runBlocking { assertNull(db.traceDao().get(3)); assertNotNull(db.traceDao().get(2)) }
        waitUntil { SessionRecordingStore.list(recordings).size == 4 }
        for (isWhole in listOf(true, false)) assertEquals(sessions().map { it.startTime }.toSet(), SessionRecordingStore.list(recordings).filter { it.isWhole == isWhole }.map { it.startTimeMillis }.toSet())
    }

    @Test
    fun everythingCanBeSelectedAndUnselected() {
        startSelecting()
        tap("select_all_button")
        compose.onNode(hasText("52 selected")).assertExists()
        tap("select_all_button")
        compose.onNode(hasText("0 selected")).assertExists()
        tap("select_all_button")
        assertEquals("3 whole sessions", delete())
        waitUntil { sessions().isEmpty() && events().isEmpty() }
        waitUntil { SessionRecordingStore.list(recordings).isEmpty() }
    }

    @Test
    fun aNightWithoutSnoringCanBeDeletedToo() {
        val quiet = runBlocking {
            db.sessionDao().insertSession(
                MonitoringSession(startTime = 1_790_000_000_000L, endTime = 1_790_028_800_000L, monitoredMinutes = 480.0, detectionSettings = NightCounter.markOf(DetectionConfig()))
            )
        }
        waitUntil { model().history.value?.sessions?.size == 4 }
        startSelecting()
        tap(night(quiet))
        compose.onNode(hasText("1 selected")).assertExists()
        assertEquals("1 whole session", delete())
        waitUntil { sessions().size == 3 }
        assertEquals(24, events().size)
    }

    /** A session can't be stored if the disk is full, for example. */
    @Test
    fun anEpisodeWithoutASessionCanBeDeletedWithItsNight() {
        val lost = SnoreEvent(timestamp = 1_790_000_000_000L, durationSeconds = 30.0, maxDb = 50f)
        runBlocking { db.snoreDao().insertEvent(lost) }
        waitUntil { model().history.value?.nights?.size == 4 }
        startSelecting()
        tap("select_night_${lost.timestamp}")
        compose.onNode(hasText("1 selected")).assertExists()
        delete()
        waitUntil { events().size == 24 }
        assertTrue(events().none { it.timestamp == lost.timestamp })
        assertEquals(3, sessions().size)
    }

    @Test
    fun aLongPressStartsWithThatEntry() {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("snore_event_card_23"))
        compose.onNodeWithTag("snore_event_card_23").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNode(hasText("1 selected")).assertExists()
        compose.onNodeWithTag("export_selected_button").assertIsEnabled()
        assertTrue("episode 23" in "episode ${model().selection.value!!.events.single()}")
        tap("exit_selection_button")
        assertNull(model().selection.value)
        assertEquals("Nothing was deleted", 24, events().size)
    }

    @Test
    fun theSessionThatIsGoingOnStays() {
        running.value = 3
        compose.waitForIdle()
        startSelecting()
        compose.onNodeWithTag(night(3)).assertIsNotEnabled()
        tap("select_all_button")
        delete()
        waitUntil { sessions().size == 1 }
        assertEquals(listOf(3L), sessions().map { it.id })
        assertEquals("With all its episodes", (17..24).toSet(), events().map { it.id }.toSet())
    }

    private fun model(): SnoreViewModel {
        lateinit var model: SnoreViewModel
        scenario.onActivity { model = it.viewModels<SnoreViewModel>().value }
        return model
    }

    /** A minute with two episodes, and with a recording if [isRecorded]. */
    private fun minute(isRecorded: Boolean): HistoryNight {
        fun event(id: Int) = SnoreEvent(id = id, timestamp = id * 20_000L, durationSeconds = 5.0, maxDb = 40f, sessionId = 1)
        val session = MonitoringSession(id = 1, startTime = 0, endTime = 60_000, monitoredMinutes = 1.0)
        val recording = SessionRecording(0, listOf(SoundPart(File("0-60000.aac"), 0, 60_000, isOfWholeNight = true)))
        return HistoryNight.of(listOf(SnoreSession(listOf(event(1), event(2)), session)), listOfNotNull(recording.takeIf { isRecorded }))
    }

    @Test
    fun aSessionIsTickedWithItsEntriesButNotTheOtherWayRound() {
        val night = minute(isRecorded = true)
        val session = night.sessions.single()
        val (quiet, episode) = night.entries
        val times = setOf(0L, 25_000L, 45_000L)
        val whole = Selection().toggle(night, session)
        assertEquals(Selection(setOf(1, 2), setOf(1), times), whole)
        assertEquals("Not whole any more", Selection(setOf(2), emptySet(), times), whole.toggle(night, episode))
        assertEquals("Without one of the others neither", Selection(setOf(1, 2), emptySet(), times - 0), whole.toggle(night, quiet))
        assertEquals(Selection(), whole.toggle(night, session))
        val each = night.entries.fold(Selection()) { all, entry -> all.toggle(night, entry) }
        assertFalse("The night itself stays", each.contains(night, session))
        assertEquals(whole, each.toggle(night, session))
        assertEquals(5, whole.count(listOf(night)))
    }

    @Test
    fun onlyWhatIsOnTheScreenIsTicked() {
        for (night in listOf(minute(isRecorded = true), minute(isRecorded = false))) {
            val quiet = Selection(quiet = setOf(0L, 25_000L, 45_000L))
            assertEquals(quiet, Selection.all(listOf(night), running = null, EntryFilter(HistoryFilter.QUIET)))
            assertEquals(quiet, Selection().toggle(night, null, EntryFilter(HistoryFilter.QUIET)))
            assertTrue("The night looks ticked nevertheless", quiet.contains(night, null, EntryFilter(HistoryFilter.QUIET)))
            assertFalse(quiet.contains(night, null, EntryFilter(HistoryFilter.ALL)))
            assertEquals(Selection(), quiet.toggle(night, null, EntryFilter(HistoryFilter.QUIET)))
            assertEquals(Selection(setOf(1, 2)), Selection().toggle(night, null, EntryFilter(HistoryFilter.SNORING)))
            assertTrue(quiet.canExport && quiet.canDelete)
        }
        val paused = HistoryNight.of(listOf(SnoreSession(emptyList(), MonitoringSession(id = 1, startTime = 0, endTime = 60_000, monitoredMinutes = 0.0, gaps = "0-60000 MEDIA"))), emptyList())
        val session = Selection().toggle(paused, null)
        assertEquals("It is one entry then", 1, session.count(listOf(paused)))
        assertFalse(session.canExport)
        assertTrue(session.canDelete)
    }
}
