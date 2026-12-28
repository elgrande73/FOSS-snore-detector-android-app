package com.aistudio.snoredetector.afkwd

import android.view.KeyEvent
import com.aistudio.snoredetector.afkwd.data.PlaybackOrder
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord
import com.aistudio.snoredetector.afkwd.keyboard.ShortcutAction
import com.aistudio.snoredetector.afkwd.keyboard.Shortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackAndShortcutsTest {

    private val events = (1..5).map {
        SnoreEvent(it, 100L - it, 2.0, 60f, 0f, 0f, 0f, 0f, audioFilePath = if (it % 2 == 1) "clip$it" else null)
    }

    private fun neighbour(current: Int?, step: Int = 1) =
        PlaybackOrder.neighbour(events, current, step) { it.audioFilePath != null }?.id

    @Test
    fun movesThroughTheListAndSkipsEventsWithoutAudio() {
        assertEquals(1, neighbour(null))
        assertEquals(3, neighbour(1))
        assertEquals(3, neighbour(2))
        assertNull(neighbour(5))
        assertEquals(3, neighbour(5, step = -1))
        assertNull(neighbour(1, step = -1))
        assertEquals("A deleted recording starts over", 1, neighbour(42))
    }

    @Test
    fun aMissingFileIsNotPlayable() {
        assertFalse(PlaybackOrder.hasAudio(events[0]))
        assertFalse(PlaybackOrder.hasAudio(events[1]))
    }

    @Test
    fun chordsSurviveBeingStored() {
        listOf(
            KeyChord.DEFAULT_MONITORING,
            KeyChord(KeyEvent.KEYCODE_F5),
            KeyChord(KeyEvent.KEYCODE_SPACE, ctrl = true, alt = true, shift = true)
        ).forEach { assertEquals(it, KeyChord.parse(it.toString())) }
        assertEquals("Ctrl+M", KeyChord.DEFAULT_MONITORING.toString())
        assertNull(KeyChord.parse("Ctrl+NOT_A_KEY"))
        assertNull(KeyChord.parse(null))
    }

    @Test
    fun monitoringShortcutNeedsAModifierAndAvoidsTextEditing() {
        assertTrue(KeyChord.DEFAULT_MONITORING.isAllowedForMonitoring)
        assertTrue(KeyChord(KeyEvent.KEYCODE_F5).isAllowedForMonitoring)
        assertFalse(KeyChord(KeyEvent.KEYCODE_M).isAllowedForMonitoring)
        assertFalse(KeyChord(KeyEvent.KEYCODE_M, shift = true).isAllowedForMonitoring)
        assertFalse(KeyChord(KeyEvent.KEYCODE_C, ctrl = true).isAllowedForMonitoring)
        assertFalse("Used for tabs", KeyChord(KeyEvent.KEYCODE_1, ctrl = true).isAllowedForMonitoring)
        assertFalse(KeyChord(KeyEvent.KEYCODE_TAB, alt = true).isAllowedForMonitoring)
        assertFalse(KeyChord(KeyEvent.KEYCODE_CTRL_LEFT, ctrl = true).isAllowedForMonitoring)
    }

    @Test
    fun globalShortcutsNeedModifiers() {
        val monitoring = KeyChord.DEFAULT_MONITORING
        assertEquals(ShortcutAction.TOGGLE_MONITORING, Shortcuts.beforeFocus(monitoring, monitoring))
        assertEquals(ShortcutAction.TAB_3, Shortcuts.beforeFocus(KeyChord(KeyEvent.KEYCODE_3, ctrl = true), monitoring))
        assertNull(Shortcuts.beforeFocus(KeyChord(KeyEvent.KEYCODE_3), monitoring))
        assertNull(Shortcuts.beforeFocus(KeyChord(KeyEvent.KEYCODE_SPACE), monitoring))
        assertNull("The default no longer works once changed",
            Shortcuts.beforeFocus(monitoring, KeyChord(KeyEvent.KEYCODE_F5)))
    }

    @Test
    fun plainKeysOnlyWorkWhereSomethingCanBePlayedExceptHelp() {
        val space = KeyChord(KeyEvent.KEYCODE_SPACE)
        assertEquals(ShortcutAction.PLAY_OR_PAUSE, Shortcuts.afterFocus(space, ' ', canPlay = true))
        assertNull(Shortcuts.afterFocus(space, ' ', canPlay = false))
        assertEquals(ShortcutAction.NEXT, Shortcuts.afterFocus(KeyChord(KeyEvent.KEYCODE_N), 'n', true))
        assertEquals(ShortcutAction.PREVIOUS, Shortcuts.afterFocus(KeyChord(KeyEvent.KEYCODE_P), 'p', true))
        assertEquals(ShortcutAction.AUTOPLAY, Shortcuts.afterFocus(KeyChord(KeyEvent.KEYCODE_A), 'a', true))
        assertNull(Shortcuts.afterFocus(KeyChord(KeyEvent.KEYCODE_A, ctrl = true), null, true))
        assertEquals(ShortcutAction.SHOW_HELP,
            Shortcuts.afterFocus(KeyChord(KeyEvent.KEYCODE_SLASH, shift = true), '?', false))
        assertEquals("German layout", ShortcutAction.SHOW_HELP,
            Shortcuts.afterFocus(KeyChord(KeyEvent.KEYCODE_MINUS, shift = true), '?', true))
    }
}
