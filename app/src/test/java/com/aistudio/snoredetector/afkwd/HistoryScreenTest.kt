package com.aistudio.snoredetector.afkwd

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.Deletion
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightPiece
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.ToDelete
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.withSummary
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.ui.NightDurations
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

/** History with everything in it: nights that open, a filter, time without snoring, and the same numbers as on the dashboard. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w414dp-h922dp-420dpi")
class HistoryScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val recordings = SessionRecordingStore.directory(app)
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun clear() {
        AppTestData.resetDatabase()
        SessionRecordingStore.deleteAll(recordings)
        AppTestData.grantPermissions()
        AppTestData.preferList()
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000_000_000, 0) }
    }

    @After
    fun close() {
        scenario.close()
        clear()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("night_span")
    }

    private fun openHistory() {
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        waitFor("episode_list")
    }

    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario.onActivity { model = it.viewModels<SnoreViewModel>().value }
            return model
        }

    private val nights: List<HistoryNight> get() = model.history.value!!.nights
    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) = compose.waitUntil(15_000) { exists(tag) }
    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun scrollTo(tag: String) {
        // The list prepares what comes next before it is on the screen
        val isShown = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().any { it.layoutInfo.isPlaced }
        if (!isShown) compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
        compose.waitForIdle()
    }

    private fun tap(tag: String) {
        scrollTo(tag)
        // It can be there but behind the bar at the bottom. What is above the list can't scroll
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun texts(tag: String): String = buildString {
        fun add(node: androidx.compose.ui.semantics.SemanticsNode) {
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.forEach { append(it).append('|') }
            node.children.forEach(::add)
        }
        add(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
    }.replace('\u00A0', ' ')

    private fun night(index: Int) = "night_${nights[index].sessions.first().startMillis}"
    private fun toggle(index: Int) = "toggle_night_${nights[index].sessions.first().startMillis}"
    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/nights-$name.png") }
    }

    @Test
    fun theDashboardAndHistorySayTheSame() {
        AppTestData.seed()
        launch()
        waitFor("night_room")
        val dashboard = texts("last_night_card")
        val night = nights.first()
        val shown = NightDurations.of(night)
        assertEquals("8 min 32 s", shown.snoring)
        assertEquals("6 h 25 min", shown.monitored)
        for (text in listOf(shown.snoring, shown.monitored, "2% of the time, up to 2 min 4 s at a stretch, 4 strong episodes", "|${night.summary!!.score}|")) assertTrue("$text in $dashboard", dashboard.contains(text))

        openHistory()
        compose.waitUntil(10_000) { "Room: " in texts(night(0)) }
        val history = texts(night(0))
        for (text in listOf("${shown.monitored} monitored", "${shown.snoring} of snoring (2%), ${shown.quiet} without", "Up to 2 min 4 s at a stretch, 4 strong episodes, snore score ${night.summary!!.score}")) {
            assertTrue("$text in $history", history.contains(text))
        }
        assertTrue("The reason why it is not eight hours", history.contains("Not monitored, 1 h 35 min (paused for media)"))
        for (text in listOf(dashboard, history)) assertTrue(text, "Room: 31 dB, quiet" in text && "can be missing" !in text)
        assertEquals(NightStats.summarize(runBlocking { AppDatabase.getDatabase(app).sessionDao().getAllSessionsOnce() }), nights.asReversed().map { it.summary })
        screenshot("all")
    }

    @Test
    fun aRunningNightIsStoredMoreOftenOnlyWhileSomebodyLooks() {
        AppTestData.seed()
        launch()
        val isSaveDue = ReflectionHelpers.getStaticField<AtomicBoolean>(SnoreDetectionService::class.java, "isSaveDue")
        val running = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
        fun isSaved(seconds: Long): Boolean {
            isSaveDue.set(false)
            // The screen has a clock of its own in tests
            compose.mainClock.advanceTimeBy(seconds * 1000)
            ShadowLooper.idleMainLooper(seconds, TimeUnit.SECONDS)
            compose.waitForIdle()
            return isSaveDue.get()
        }
        running.value = 3
        try {
            assertFalse("Not on the dashboard, which shows what the microphone hears right now", isSaved(60))
            openHistory()
            assertTrue(isSaved(6))
            assertTrue(isSaved(6))
            // Whoever falls asleep here must not keep the phone busy all night
            scenario.moveToState(Lifecycle.State.CREATED)
            assertFalse(isSaved(60))
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertTrue(isSaved(6))
            running.value = null
            compose.waitForIdle()
            assertFalse(isSaved(60))
        } finally {
            running.value = null
            isSaveDue.set(false)
        }
    }

    /** Otherwise it would look like a quiet night. */
    @Test
    fun aLoudNightSaysThatSnoringCanBeMissing() {
        AppTestData.seed()
        runBlocking {
            val traces = AppDatabase.getDatabase(app).traceDao()
            for (id in 2L..3L) TraceCodec.decode(traces.get(id)!!.data)!!.let { trace ->
                traces.save(SessionTrace(id, TraceCodec.encode(Trace(trace.startMillis, trace.points, trace.roomDb.mapIndexed { minute, db -> if (minute in 60 until 120) 52f + minute % 5 else db }))))
            }
        }
        launch()
        val warning = Regex("From \\d+:\\d+ [AP]M to \\d+:\\d+ [AP]M the room was loud, up to 56 dB. Faint snores can be missing there.")
        fun plain(text: String) = text.replace('\u202f', ' ').replace('\u00a0', ' ')
        compose.waitUntil(10_000) { warning.containsMatchIn(plain(texts("last_night_card"))) }
        openHistory()
        compose.waitUntil(10_000) { warning.containsMatchIn(plain(texts(night(0)))) }
        // A night that is closed only says what is unusual
        scrollTo(night(1))
        compose.waitUntil(10_000) { warning.containsMatchIn(plain(texts(night(1)))) }
        assertFalse("Room: " in texts(night(1)))
        assertFalse(plain(texts(night(1))), "31 dB" in texts(night(1)))
        // The settings take the same number: seven more than on the dashboard
        compose.onNodeWithTag(AppTab.SETTINGS.testTag).performClick()
        for (tag in listOf("section_detection", "criterion_loudness")) {
            compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag(tag))
            if (tag == "section_detection") compose.onNodeWithTag(tag).performClick()
        }
        compose.waitUntil(10_000) { "In your latest night, that was from 38 dB on." in texts("criterion_loudness") }
    }

    @Test
    fun aNightShowsEverythingFromItsStartToItsEnd() {
        AppTestData.seed()
        launch()
        openHistory()
        // The newest one is open. Every entry is there and says how long it was
        for (entry in nights.first().entries) when (entry) {
            is NightEntry.Snoring -> scrollTo("snore_event_card_${entry.event.id}")
            is NightEntry.Quiet -> {
                scrollTo("quiet_${entry.startMillis}")
                assertTrue(texts("quiet_${entry.startMillis}").contains("No snoring, "))
                assertFalse("Only a whole night has a recording of it", exists("play_quiet_${entry.startMillis}"))
            }
            is NightEntry.NotMonitored -> {
                scrollTo("not_monitored_${entry.startMillis}")
                assertTrue(texts("not_monitored_${entry.startMillis}").contains("Not monitored, 1 h 35 min (paused for media)"))
            }
        }
        // The others are one tap away
        val older = nights[1].events.first().id
        scrollTo(night(1))
        assertFalse(exists("snore_event_card_$older"))
        tap(toggle(1))
        scrollTo("snore_event_card_$older")
        tap(toggle(1))
        assertFalse(exists("snore_event_card_$older"))
    }

    @Test
    fun theFilterShowsSnoringOrTheRest() {
        AppTestData.seed()
        launch()
        openHistory()
        compose.onNodeWithTag("filter_all").assertIsSelected()
        val snoring = nights.first().events.last().id
        val quiet = nights.first().entries.last { it is NightEntry.Quiet }.startMillis

        tap("filter_snoring")
        assertTrue(exists("snore_event_card_$snoring") && !exists("quiet_$quiet"))
        screenshot("snoring")
        tap("filter_quiet")
        assertTrue(!exists("snore_event_card_$snoring") && exists("quiet_$quiet"))
        assertFalse("There is nothing to play one after another", exists("autoplay_button"))
        assertTrue("The totals stay those of the night", texts(night(0)).contains("8 min 32 s of snoring"))
        screenshot("quiet")
        tap("filter_all")
        assertTrue(exists("quiet_$quiet"))
    }

    @Test
    fun timeWithoutSnoringLeadsToItsPlotsWhereOtherSettingsCanBeTried() {
        AppTestData.seed()
        launch()
        openHistory()
        val quiet = nights.first().entries.filterIsInstance<NightEntry.Quiet>()[1]
        // What can be done with it opens below it, as with an episode
        tap("quiet_${quiet.startMillis}")
        tap("show_in_analysis_${quiet.startMillis}")
        waitFor("chart_likeness")
        val window = model.openedAnalysis.value!!.focus!!
        assertEquals(quiet.startMillis..quiet.endMillis, window)
        screenshot("analysis-of-quiet")
        val before = texts("found_text")
        compose.onNodeWithTag("try_likeness").performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        assertNotEquals("Other settings find something", before, texts("found_text"))
    }

    @Test
    fun anEpisodeCanBeShownInThePlotsToo() {
        AppTestData.seed()
        launch()
        openHistory()
        val episode = nights.first().entries.filterIsInstance<NightEntry.Snoring>().first()
        tap("event_${episode.event.id}_toggle")
        tap("show_in_analysis_${episode.event.id}")
        waitFor("chart_likeness")
        assertEquals(episode.startMillis..episode.endMillis, model.openedAnalysis.value!!.focus)
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("episode_list")
    }

    @Test
    fun aWholeNightCanBeHeardWithoutSnoringToo() {
        val start = Calendar.getInstance().apply { add(Calendar.DATE, -1); set(Calendar.HOUR_OF_DAY, 21); set(Calendar.MINUTE, 30) }.timeInMillis
        AppTestData.seedLongNight(start)
        launch()
        openHistory()
        val night = nights.single()
        val quiet = night.entries.filterIsInstance<NightEntry.Quiet>().first { it.seconds > 600 }
        tap("play_quiet_${quiet.startMillis}")
        compose.waitUntil(5_000) { model.isPlaying.value }
        assertEquals(quiet.startMillis.toDouble(), model.playPosition.value!!.toDouble(), 3_000.0)
        assertTrue("Where it is, right in the row", texts("quiet_${quiet.startMillis}").contains(" of "))
        assertEquals("And only there", 1, compose.onAllNodes(hasTestTag("play_time"), useUnmergedTree = true).fetchSemanticsNodes().size)
        screenshot("whole-night")
        compose.onNodeWithTag("play_quiet_${quiet.startMillis}").performClick()
        compose.waitUntil(5_000) { !model.isPlaying.value }

        // The break is a part of the night, and leads to the analysis like everything else
        val pause = night.entries.filterIsInstance<NightEntry.NotMonitored>().single()
        scrollTo("not_monitored_${pause.startMillis}")
        assertTrue(texts("not_monitored_${pause.startMillis}").contains("Not monitored, 40 min (switched off)"))
        tap("not_monitored_${pause.startMillis}")
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("sound_text"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("And it is selected there", texts("selected_sound").contains("Not monitored, 40 min (switched off)"))
    }

    @Test
    fun timeWithoutSnoringCanBeExportedIfItWasRecorded() {
        val start = Calendar.getInstance().apply { add(Calendar.DATE, -1); set(Calendar.HOUR_OF_DAY, 21); set(Calendar.MINUTE, 30) }.timeInMillis
        AppTestData.seedLongNight(start)
        launch()
        openHistory()
        val night = nights.single()
        val (first, second) = night.entries.filterIsInstance<NightEntry.Quiet>().sortedBy { it.seconds }.take(2).sortedBy { it.startMillis }
        val pause = night.entries.filterIsInstance<NightEntry.NotMonitored>().single()
        // A long press starts with it, as with an episode
        scrollTo("quiet_${first.startMillis}")
        compose.onNodeWithTag("quiet_${first.startMillis}").performTouchInput { longClick(centerLeft.copy(x = 60f)) }
        compose.waitForIdle()
        assertEquals(Selection(quiet = setOf(first.startMillis)), model.selection.value)
        compose.onNodeWithTag("export_selected_button").assertIsEnabled()
        compose.onNodeWithTag("delete_selected_button").assertIsEnabled()
        scrollTo("not_monitored_${pause.startMillis}")
        assertFalse("There is nothing to export or to delete", exists("select_quiet_${pause.startMillis}"))
        tap("select_quiet_${second.startMillis}")
        compose.onNodeWithTag("select_quiet_${second.startMillis}").assertIsOn()
        assertTrue(shows("2 selected"))
        screenshot("selecting-quiet")

        tap("export_selected_button")
        assertTrue(shows("Export 2 entries"))
        assertTrue("How large it gets", shows("Only the sound files (${SessionRecordingStore.formatSize(((first.seconds + second.seconds) * 32_000).toLong())})"))
        System.getenv("SCREENSHOTS")?.let { compose.onNode(isDialog()).captureRoboImage("$it/nights-export-quiet.png") }
        compose.onNodeWithTag("export_audio_only_option").performClick()
        val file = File(app.cacheDir, "quiet.zip")
        scenario.onActivity { activity ->
            val request = shadowOf(activity).nextStartedActivityForResult
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
            shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
        }
        compose.waitUntil(30_000) { model.exportSummary.value != null }
        assertTrue(shows("2 recordings exported."))
        val time = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        ZipFile(file).use { zip ->
            // The times of a row are rounded, those of its sound are not
            val expected = listOf(first.sound!!, second.sound!!).associate { "SnoreDetector_${time.format(Date(it.startMillis))}_NoSnoring.wav" to 44 + (it.endMillis - it.startMillis) * 32 }
            assertEquals(expected, zip.entries().asSequence().associate { it.name to it.size })
        }
        file.delete()
    }

    @Test
    fun withoutAFilePickerTheAppSaysSo() {
        AppTestData.seed()
        launch()
        openHistory()
        // On some phones, somebody has removed it
        shadowOf(app).checkActivities(true)
        tap("history_menu_button")
        compose.onNodeWithTag("export_csv_button").performClick()
        compose.onNodeWithTag("export_csv_file_option").performClick()
        compose.waitForIdle()
        assertEquals("This phone has no app for choosing files", ShadowToast.getTextOfLatestToast())
        shadowOf(app).checkActivities(false)
    }

    @Test
    fun nightsOfVersionOneCanBeDeleted() {
        val db = AppDatabase.getDatabase(app)
        val day = 86_400_000L
        runBlocking {
            for (night in 1..12) {
                val episode = SnoreEvent(timestamp = System.currentTimeMillis() - night * day, durationSeconds = 60.0, maxDb = 61f)
                val session = MonitoringSession(startTime = episode.timestamp, endTime = episode.endMillis, monitoredMinutes = 0.0, isBackfilled = true).withSummary(listOf(episode))
                db.snoreDao().insertEvent(episode.copy(sessionId = db.sessionDao().insertSession(session)))
            }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        compose.waitUntil(15_000) { model.history.value?.nights?.size == 12 }
        // Their sessions go with the last episode, but a moment later
        for (left in 11 downTo 6) {
            model.delete(ToDelete.of(NightPiece(nights.first(), nights.first().entries.single())), Deletion.ENTRY)
            compose.waitUntil(15_000) { nights.size == left }
        }
        model.clearAllHistory()
        compose.waitUntil(15_000) { nights.isEmpty() }
    }

    @Test
    fun wholeNightsAndTheirPartsCanBeDeleted() {
        val start = Calendar.getInstance().apply { add(Calendar.DATE, -1); set(Calendar.HOUR_OF_DAY, 21); set(Calendar.MINUTE, 30) }.timeInMillis
        val (first, second) = AppTestData.seedLongNight(start, isRecorded = false)
        launch()
        openHistory()
        compose.onNodeWithTag(night(0)).performTouchInput { longClick(topCenter.copy(y = 30f)) }
        compose.waitForIdle()
        assertEquals(setOf(first, second), model.selection.value!!.sessions)
        // After a break, only a part of the night can go
        val sessions = nights.single().sessions
        tap("select_session_${sessions[0].startMillis}")
        assertEquals(setOf(second), model.selection.value!!.sessions)
        screenshot("selecting")
        tap("delete_selected_button")
        compose.onNodeWithTag("delete_entry").performClick()
        compose.waitUntil(10_000) { nights.singleOrNull()?.sessions?.size == 1 }
        assertEquals(first, nights.single().sessions.single().recorded!!.id)
    }
}
