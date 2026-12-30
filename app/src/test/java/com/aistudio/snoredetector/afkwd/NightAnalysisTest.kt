package com.aistudio.snoredetector.afkwd

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.viewModels
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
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
import org.robolectric.shadows.ShadowMediaPlayer

/** Why a sound counted or not, and what other settings would find. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class NightAnalysisTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var trace: Trace

    @Before
    fun open() {
        AppTestData.resetDatabase()
        AppTestData.grantPermissions()
        AppTestData.seed()
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000_000_000, 0) }
        trace = runBlocking { TraceCodec.decode(AppDatabase.getDatabase(ApplicationProvider.getApplicationContext<Application>()).traceDao().get(3)!!.data)!! }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("try_settings_button")
        press("try_settings_button")
        waitFor("selected_sound")
    }

    @After
    fun close() {
        scenario.close()
        AppTestData.resetDatabase()
    }

    private fun waitFor(tag: String) = compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private val model: SnoreViewModel
        get() {
            lateinit var model: SnoreViewModel
            scenario.onActivity { model = it.viewModels<SnoreViewModel>().value }
            return model
        }
    private val night get() = model.history.value!!.nights.first()

    private fun press(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun text(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString().replace(Regex("[\\u202f\\u00a0]"), " ")
    private fun slide(criterion: String, value: Float) {
        compose.onNodeWithTag("try_$criterion").performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        compose.waitForIdle()
    }

    /** Whether the values at the charts say that the selected sound meets each criterion. */
    private fun ticks() = listOf("loudness", "likeness", "repetition").map { name ->
        var isMet: Boolean? = null
        fun look(node: androidx.compose.ui.semantics.SemanticsNode) {
            node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.forEach { if (it == "Met") isMet = true else if (it == "Not met") isMet = false }
            node.children.forEach(::look)
        }
        look(compose.onNodeWithTag("measured_$name", useUnmergedTree = true).fetchSemanticsNode())
        isMet
    }

    private fun screenshot(name: String) {
        System.getenv("SCREENSHOTS")?.let { compose.onAllNodes(isRoot())[0].captureRoboImage("$it/analysis-$name.png") }
    }

    @Test
    fun aTappedSoundShowsItsValuesAndWhetherItCounted() {
        assertEquals("Tap a sound to see why it counted or not.", text("sound_text"))
        screenshot("start")
        compose.onNodeWithTag("chart_loudness").performScrollTo().performTouchInput { click(center) }
        compose.waitForIdle()
        val sound = trace.points.minBy { abs(it.startMillis - 250 - model.playPosition.value!!) }
        assertEquals("The line is right before the sound", sound.startMillis - 250.0, model.playPosition.value!!.toDouble(), 1.0)
        assertEquals("+${sound.loudness.toInt()} dB", textsIn("measured_loudness"))
        // In the chart it is at its level, and the numbers add up
        val (level, above, room) = Regex("(\\d+) dB, (\\d+) dB above the room \\((\\d+) dB\\)").find(textsIn("selected_sound").replace('\u00a0', ' '))!!.destructured
        assertEquals(sound.loudness.toInt(), above.toInt())
        assertTrue(room, room.toInt() in 30..32)
        assertEquals(level.toInt(), above.toInt() + room.toInt())
        assertEquals(listOf(sound.loudness >= 7f, sound.likeness >= 55f, sound.series >= 3), ticks())
        assertTrue(text("sound_text"), text("sound_text").startsWith(if (sound.isSnore) "Counted as a snore" else "Not counted: "))
        screenshot("tapped")
    }

    @Test
    fun whereTheAppDidNotListenTheAnalysisSaysWhyLikeTheChart() {
        val gap = night.entries.filterIsInstance<NightEntry.NotMonitored>().single()
        compose.onNodeWithTag("chart_loudness").performScrollTo().performTouchInput {
            val middle = ((gap.startMillis + gap.endMillis) / 2 - night.range.first).toFloat() / (night.range.last - night.range.first)
            click(Offset(width * (0.12f + 0.88f * middle), centerY))
        }
        compose.waitForIdle()
        assertTrue("${model.playPosition.value}", model.playPosition.value!! in gap.startMillis..gap.endMillis)
        assertEquals("Not monitored, 1 h 35 min (paused for media)", text("sound_text"))
        assertTrue(text("sound_title"), " – " in text("sound_title"))
        assertFalse("There is no sound with values", compose.onAllNodes(hasTestTag("measured_loudness"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("play_night_button").assertIsNotEnabled()
        screenshot("pause")
        // Whatever settings are tried, nobody listened
        compose.onNodeWithTag("preset_SENSITIVE").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("Not monitored, 1 h 35 min (paused for media)", text("sound_text"))
        // The arrows lead to the sounds before and after it
        val after = trace.points.indexOfFirst { it.startMillis > (gap.startMillis + gap.endMillis) / 2 }
        press("next_sound_button")
        assertEquals(trace.points[after].startMillis - 250, model.playPosition.value!!)
        press("previous_sound_button")
        assertEquals(trace.points[after - 1].startMillis - 250, model.playPosition.value!!)
    }

    private fun textsIn(tag: String): String {
        val found = ArrayList<String>()
        fun look(node: androidx.compose.ui.semantics.SemanticsNode) {
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.forEach { found += it.text }
            node.children.forEach(::look)
        }
        look(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
        return found.joinToString()
    }

    @Test
    fun theArrowsLeadFromSoundToSound() {
        val snore = trace.points.indexOfFirst { it.isSnore }
        scenario.onActivity { model.movePlayLine(trace.points[snore].startMillis, night.sound) }
        compose.waitForIdle()
        press("zoom_1")
        compose.onNodeWithTag("play_night_button").performScrollTo().assertIsEnabled()
        for (step in 1..40) press("next_sound_button")
        assertEquals("Also far away from what the charts showed", trace.points[snore + 40].startMillis - 250, model.playPosition.value!!)
        assertFalse("There is nothing to look for", compose.onAllNodes(hasTestTag("show_line_button")).fetchSemanticsNodes().isNotEmpty())
        press("previous_sound_button")
        assertEquals(trace.points[snore + 39].startMillis - 250, model.playPosition.value!!)
        assertFalse("Selecting is not playing", model.isPlaying.value)
    }

    /** The times of sections are whole seconds, but a sound begins at any time, for example just before a pause or right after it. */
    @Test
    fun theArrowsLeadPastAPauseInBothDirections() {
        val pause = night.entries.filterIsInstance<NightEntry.NotMonitored>().single()
        val before = trace.points.indexOfLast { it.startMillis < pause.startMillis + 1_000 }
        assertTrue("Both begin within the pause as it is shown", trace.points.subList(before, before + 2).all { it.startMillis in pause.startMillis until pause.endMillis })
        scenario.onActivity { model.movePlayLine(trace.points[before - 2].startMillis - 250, night.sound) }
        compose.waitForIdle()
        /** The number of the sound at the line, and whether it is shown as one. */
        fun after(button: String): Pair<Int, Boolean> {
            press(button)
            return trace.points.indexOfFirst { it.startMillis == model.playPosition.value!! + 250 } to text("sound_text").startsWith("Not counted: ")
        }
        assertEquals((before - 1..before + 4).map { it to true }, List(6) { after("next_sound_button") })
        assertEquals((before + 3 downTo before - 2).map { it to true }, List(6) { after("previous_sound_button") })
    }

    /** At the end of the page, everything would move down as soon as a text is shorter, and the next tap would move a slider. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun theArrowsStayUnderTheFingerAtTheEndOfThePage() {
        // Before an episode, in it and after it: some sounds were recorded, others were not, which makes the texts longer
        val episode = trace.points.indexOfFirst { it.isSnore }
        scenario.onActivity { model.movePlayLine(trace.points[episode - 4].startMillis - 250, night.sound) }
        compose.waitForIdle()
        compose.onNodeWithTag("break_60").performScrollTo()
        fun place(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y
        val results = ArrayList<Float>()
        val isInEpisode = HashSet<Boolean>()
        press("next_sound_button")
        press("previous_sound_button")
        val lines = HashSet<Int>()
        val places = List(45) {
            press("next_sound_button")
            lines += text("sound_title").length / 20
            results += place("found_text")
            isInEpisode += "Episode " in textsIn("selected_sound")
            place("next_sound_button")
        }
        assertTrue("Short and long texts", lines.size > 1)
        assertEquals(places.toString(), 1, places.distinct().size)
        // What the box says about an episode comes and goes. Once there was room for it, nothing below it moves either
        assertEquals(results.toString(), 1, results.dropWhile { it < results.max() }.distinct().size)
        assertEquals(setOf(true, false), isInEpisode)
    }

    @Test
    fun whatWasNotRecordedSaysSo() {
        val quiet = night.entries.last { it is NightEntry.Quiet }
        val sound = trace.points.first { it.startMillis > quiet.startMillis + 60_000 }
        scenario.onActivity { model.movePlayLine(sound.startMillis - 250, night.sound) }
        compose.waitForIdle()
        assertTrue(text("sound_title"), text("sound_title").endsWith(" s, not recorded"))
        compose.onNodeWithTag("play_night_button").performScrollTo().assertIsNotEnabled()
        // Its values are there all the same
        assertEquals(3, ticks().size)
    }

    @Test
    fun aSnoreSaysWhatItsEpisodeIsLike() {
        val episode = night.entries.filterIsInstance<NightEntry.Snoring>()[1]
        val snores = trace.points.filter { it.isSnore && it.startMillis in episode.event.timestamp - 100..episode.event.endMillis }
        scenario.onActivity { model.movePlayLine(snores[1].startMillis - 250, night.sound) }
        compose.waitForIdle()
        assertTrue(textsIn("selected_sound"), "Episode " in textsIn("selected_sound") && ": ${snores.size} snores without a break. After it, no snore came for 30 s." in textsIn("selected_sound").replace('\u00a0', ' '))
        screenshot("episode")
        // The sounds outside of it have none
        scenario.onActivity { model.movePlayLine(trace.points.last { it.startMillis < episode.startMillis - 30_000 }.startMillis - 250, night.sound) }
        compose.waitForIdle()
        assertFalse("Episode " in textsIn("selected_sound"))
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** All nights are counted again, which other threads do. */
    private fun apply() {
        compose.onNodeWithTag("apply_tried_button").performClick()
        compose.waitUntil(15_000) { !model.isCounting.value && model.applied.value != null }
    }

    @Test
    fun theEndOfAnEpisodeCanBeTriedToo() {
        press("break_60")
        assertEquals("Nothing changes until somebody says so", 30, model.detection.value.maxBreak)
        press("break_10")
        screenshot("break")
        apply()
        assertEquals(DetectionConfig(maxBreak = 10), model.detection.value)
        press("preset_LOUD_ONLY")
        apply()
        assertEquals("A preset has nothing to do with it", DetectionConfig(12f, 60f, 4, 10), model.detection.value)
    }

    @Test
    fun otherSettingsShowAtOnceWhatTheyFind() {
        val inUse = text("found_text")
        assertTrue(inUse, inUse.startsWith("8 min 32 s of snoring\n8 episodes, "))
        assertFalse("There is nothing to apply", exists("tried_settings"))
        // A sound that is too little like a snore
        val sound = trace.points.first { !it.isSnore && it.loudness >= 12f && it.likeness in 40f..54f && it.series >= 3 }
        scenario.onActivity { model.movePlayLine(sound.startMillis - 250, night.sound) }
        compose.waitForIdle()
        assertEquals(listOf(true, false, true), ticks())
        slide("likeness", 40f)
        assertEquals(listOf(true, true, true), ticks())
        assertEquals("Counted as a snore.", text("sound_text"))
        val lines = textsIn("tried_settings_text").replace('\u00a0', ' ').split(", ")
        assertEquals(lines.toString(), "Not applied yet. In this night:", lines[0])
        assertTrue(lines.toString(), Regex("(\\d+ h )?(\\d+ min )?(\\d+ s )?of snoring instead of 8 min 32 s").matches(lines[1]))
        assertTrue(lines.toString(), Regex("\\d+ episodes instead of 8").matches(lines[2]))
        assertTrue("The same as in the analysis", text("found_text").startsWith(lines[1].substringBefore(" instead") + "\n" + lines[2].substringBefore(" instead")))
        slide("loudness", 20f)
        assertTrue("It says what is missing with these settings", sound.loudness >= 20f || text("sound_text") == "Not counted: too quiet compared with the room.")
        screenshot("tried")
        assertEquals("Nothing changes until somebody says so", DetectionConfig(), model.detection.value)
        compose.onNodeWithTag("reset_tried_button").performClick()
        compose.waitForIdle()
        assertEquals(inUse, text("found_text"))
        assertFalse(exists("tried_settings"))
    }

    @Test
    fun aNightWithTheSameResultSaysSo() {
        // All its snores are far above these limits
        slide("loudness", 8f)
        assertEquals("Not applied yet. In this night:, The result is the same.", textsIn("tried_settings_text"))
        slide("loudness", 7f)
        assertFalse("Back at what is in use, there is nothing to apply", exists("tried_settings"))
    }

    /** Of these nights, only the episodes were recorded, and not all of them. */
    @Test
    fun whatWasRecordedOfTheMarkedPartCanBeSaved() {
        val sounds = night.sounds.values.sortedBy { it.startMillis }
        // Time without snoring after the first episode
        scenario.onActivity { model.movePlayLine(sounds[0].endMillis + 600_000) }
        compose.waitForIdle()
        press("mark_part_button")
        assertFalse("Nothing was recorded there", exists("save_part_button"))
        assertTrue("But it can be deleted", exists("delete_part_button"))
        press("stop_marking_button")

        // The episode, and with a drag of its first border only what is left of it
        scenario.onActivity { model.movePlayLine(sounds[0].startMillis + 5_000) }
        compose.waitForIdle()
        press("mark_part_button")
        screenshot("marked")
        repeat(3) { press("start_later_button") }
        repeat(2) { press("end_later_button") }
        val episode = night.events[0]
        press("save_part_button")
        val uri = Uri.parse("content://test/part.wav")
        val saved = ByteArrayOutputStream()
        shadowOf(ApplicationProvider.getApplicationContext<Application>().contentResolver).registerOutputStream(uri, saved)
        scenario.onActivity { activity ->
            val request = shadowOf(activity).nextStartedActivityForResult
            val time = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(episode.timestamp + 3_000))
            assertEquals("SnoreDetector_${time}_Part.wav", request.intent.getStringExtra(Intent.EXTRA_TITLE))
            shadowOf(activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(uri))
        }
        compose.waitUntil(10_000) { !model.exportInProgress.value && saved.size() > 44 }
        assertEquals("One more second was recorded after it, and the rest is left out", episode.durationSeconds - 3 + 1, (saved.size() - 44) / 32_000.0, 0.1)
    }
}
