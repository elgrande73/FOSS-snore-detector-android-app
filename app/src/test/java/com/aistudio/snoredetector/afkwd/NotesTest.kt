package com.aistudio.snoredetector.afkwd

import androidx.activity.viewModels
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import com.aistudio.snoredetector.afkwd.data.EntryFilter
import com.aistudio.snoredetector.afkwd.data.Heard
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryFilter
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightPiece
import com.aistudio.snoredetector.afkwd.data.Note
import com.aistudio.snoredetector.afkwd.data.QuietTime
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.commonLabels
import com.aistudio.snoredetector.afkwd.data.heardIn
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.ui.historyRows
import com.aistudio.snoredetector.afkwd.ui.shortened
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Notes" and "What was heard without snoring" in CONCEPT.md. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class NotesTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun clean() = AppTestData.resetDatabase()

    @After
    fun close() {
        scenario?.close()
        AppTestData.resetDatabase()
    }

    private fun night(events: List<SnoreEvent>, notes: List<Note>, heard: String? = null) =
        HistoryNight.of(listOf(SnoreSession(events, MonitoringSession(1, 0, 600_000, 10.0, heard = heard))), emptyList(), notes)

    private fun event(id: Int, from: Long, until: Long) = SnoreEvent(id, from * 1000, (until - from).toDouble(), 50f, sessionId = 1)

    @Test
    fun aNoteBelongsToATimeAndNotToAnEntry() {
        val notes = listOf(Note(1, 100_000, 160_000, "loud, on my back"), Note(2, 170_000, 300_000, "cat"))
        fun shown(vararg events: SnoreEvent) = night(events.toList(), notes).let { night -> night.entries.map { it.startMillis / 1000 to night.noteOf(it) } }
        assertEquals(listOf(0L to null, 100L to "loud, on my back", 160L to "cat", 400L to null, 420L to null), shown(event(1, 100, 160), event(2, 400, 420)))
        assertEquals("With other settings, the episode is shorter", listOf(0L to null, 110L to "loud, on my back", 150L to "cat"), shown(event(1, 110, 150)))
        assertEquals("Or a part of a longer one, where both are", listOf(0L to null, 90L to "loud, on my back, cat", 310L to null), shown(event(1, 90, 310)))
        assertEquals("Or gone", listOf(0L to "loud, on my back, cat"), shown())
        assertNull("Nobody listened there", night(emptyList(), listOf(Note(3, 700_000, 800_000, "x"))).let { it.noteOf(it.entries.single()) })
    }

    @Test
    fun theMostCommonLabelsAreOffered() {
        fun note(at: Long, text: String) = Note(at, at, at + 1, text)
        assertEquals(listOf("cat", "funny", "loud"), note(1, " cat,funny ; loud\n").labels)
        val notes = listOf(note(1, "cat, funny"), note(2, "Cat"), note(3, "trains"), note(4, "cat"), note(5, "funny"))
        assertEquals("However they are written, and the newest one first if they are equal", listOf("cat", "funny", "trains"), notes.commonLabels())
        assertNull(Note.clean("  \n"))
        assertEquals(Note.MAX_LENGTH, Note.clean("x".repeat(500))!!.length)
        assertEquals(listOf("cat", "talks about the tra…"), listOf("cat", "talks about the train to Berlin").map { it.shortened() })
    }

    @Test
    fun whatWasHeardIsSaidInAFewWords() {
        val stored = listOf(QuietTime(0, mapOf(Heard.TOO_QUIET to 40, Heard.TALKING to 3, Heard.NOISE to 9)), QuietTime(200_000, mapOf(Heard.TOO_QUIET to 4, Heard.UNLIKE_A_SNORE to 6)), QuietTime(400_000, emptyMap()))
        val times = QuietTime.decode(QuietTime.encode(stored))
        assertEquals(stored.map { it.startMillis to it.seconds }, times.map { it.startMillis to it.seconds })
        fun heard(from: Long, until: Long) = times.heardIn(NightEntry.Quiet(from * 1000, until * 1000))
        assertEquals("What the network recognized comes first, the longest one before the others", listOf(Heard.NOISE, Heard.TALKING), heard(0, 100))
        assertEquals("Otherwise what fits most of it", listOf(Heard.UNLIKE_A_SNORE), heard(200, 300))
        assertEquals(listOf(Heard.SILENCE), heard(400, 600))
        assertEquals("After a false alarm in between", listOf(Heard.NOISE, Heard.TALKING), heard(0, 300))
        assertEquals("Nobody noted it", emptyList<Heard>(), heard(100, 150))
        assertEquals("Of a newer version", listOf(mapOf(Heard.NOISE to 2)), QuietTime.decode("5 SINGING=7,NOISE=2;x").map { it.seconds })
    }

    @Test
    fun searchingFindsNotesAndWhatWasHeard() {
        val heard = QuietTime.encode(listOf(QuietTime(0, mapOf(Heard.TALKING to 3)), QuietTime(160_000, mapOf(Heard.TOO_QUIET to 3))))
        val night = night(listOf(event(1, 100, 160)), listOf(Note(1, 100_000, 160_000, "Funny, on my back")), heard)
        val history = History(listOf(night))
        fun found(filter: EntryFilter) = historyRows(history, filter, emptyMap()).drop(1).map { it.key.substringAfterLast('_') }
        assertEquals(listOf("2", "1", "0"), found(EntryFilter()))
        assertEquals("The episode with this note", listOf("1"), found(EntryFilter(text = " funny ")))
        assertEquals("What the app calls like that", listOf("0"), found(EntryFilter(text = "talk", heard = setOf(Heard.TALKING))))
        assertEquals(emptyList<String>(), found(EntryFilter(HistoryFilter.QUIET, "funny")))
        assertEquals(listOf("Funny", "on my back"), history.labels)
        assertEquals(setOf(Heard.TALKING), history.words)
        // The night of what was found is open, whatever the user has done with it before
        assertTrue(history.isOpen(night, mapOf(night.key to false), isSearching = true))
        assertFalse(history.isOpen(night, mapOf(history.keyOf(night, true) to false), isSearching = true))
    }

    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario!!.onActivity { model = it.viewModels<SnoreViewModel>().value }
            return model
        }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun tap(tag: String) {
        if (!exists(tag)) compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/notes-$name.png") }
    }

    /** From the list to the note, back to the entry with one tap, and the same note below the chart. */
    @Test
    fun anEntryWithANoteIsEasyToFind() {
        AppTestData.grantPermissions()
        AppTestData.seed()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag(AppTab.HISTORY.testTag).performClick()
        compose.waitUntil(15_000) { exists("episode_list") && model.history.value != null }
        val night = model.history.value!!.nights[1]
        val episode = night.entries.filterIsInstance<NightEntry.Snoring>()[2]
        val quiet = night.entries.filterIsInstance<NightEntry.Quiet>()[3]
        assertFalse("Nobody has to see this", exists("search_panel"))
        // The dialog itself never comes to rest here, because of the cursor in its field
        model.setNote(NightPiece(night, episode), "on my back, loud")
        model.setNote(NightPiece(night, quiet), "talks about the train to Berlin")
        compose.waitUntil(10_000) { model.history.value!!.labels.size == 3 }

        tap("search_button")
        screenshot("search")
        tap("search_on my back")
        compose.onNodeWithTag("search_on my back").assertIsSelected()
        assertTrue("Its night is open", exists("snore_event_card_${episode.event.id}"))
        assertEquals("And nothing else", 1, compose.onAllNodes(hasTestTag("note_sign"), useUnmergedTree = true).fetchSemanticsNodes().size)
        tap("event_${episode.event.id}_toggle")
        assertEquals("on my back, loud", compose.onNodeWithTag("note_text", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString())
        screenshot("found")

        tap("search_talks about the train to Berlin")
        assertTrue(exists("quiet_${quiet.startMillis}") && !exists("snore_event_card_${episode.event.id}"))
        tap("quiet_${quiet.startMillis}")
        assertTrue("What can be done with it", listOf("show_in_analysis_", "note_quiet_", "delete_quiet_").all { exists(it + quiet.startMillis) })
        screenshot("quiet")
        // Without the search, everything is as before
        tap("search_button")
        assertFalse(exists("search_panel"))
        assertEquals(EntryFilter(), model.historyFilter.value)
        model.setNote(NightPiece(model.history.value!!.nights[1], quiet), " ")
        compose.waitUntil(10_000) { model.history.value!!.labels.size == 2 }
    }
}
