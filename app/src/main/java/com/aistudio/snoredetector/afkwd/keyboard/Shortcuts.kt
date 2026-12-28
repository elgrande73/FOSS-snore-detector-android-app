package com.aistudio.snoredetector.afkwd.keyboard

import android.view.KeyEvent

/** A key with modifiers. Stored as "Ctrl+Shift+M", and shown with the key names of the language. */
data class KeyChord(
    val keyCode: Int,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false
) {
    override fun toString(): String = label("Ctrl", "Alt", "Shift", SPACE)

    fun label(ctrl: String, alt: String, shift: String, space: String): String = listOfNotNull(
        ctrl.takeIf { this.ctrl }, alt.takeIf { this.alt }, shift.takeIf { this.shift },
        if (keyCode == KeyEvent.KEYCODE_SPACE) space else keyName(keyCode) ?: "?"
    ).joinToString("+")

    /** The start/stop shortcut works on every screen, so a bare letter or a key used for navigation can't be one. */
    val isAllowedForMonitoring: Boolean
        get() = keyCode in FUNCTION_KEYS ||
            ((ctrl || alt) && (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z || keyCode == KeyEvent.KEYCODE_SPACE) &&
                !(ctrl && !alt && !shift && keyCode in TEXT_EDITING_KEYS))

    /** A key that stands for something by itself, unlike Ctrl, Tab or Enter. */
    val isTyped: Boolean
        get() = keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
            keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z || keyCode == KeyEvent.KEYCODE_SPACE

    companion object {
        private const val SPACE = "Space"
        private val FUNCTION_KEYS = KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12

        // Select all, copy, paste, cut, undo
        private val TEXT_EDITING_KEYS = setOf(
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_Z
        )

        val DEFAULT_MONITORING = KeyChord(KeyEvent.KEYCODE_M, ctrl = true)

        private val NAMED_KEYS =
            (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) + FUNCTION_KEYS + KeyEvent.KEYCODE_SPACE

        private fun keyName(keyCode: Int): String? = when (keyCode) {
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (keyCode - KeyEvent.KEYCODE_A)).toString()
            in FUNCTION_KEYS -> "F${keyCode - KeyEvent.KEYCODE_F1 + 1}"
            KeyEvent.KEYCODE_SPACE -> SPACE
            else -> null
        }

        fun of(event: KeyEvent) =
            KeyChord(event.keyCode, event.isCtrlPressed, event.isAltPressed, event.isShiftPressed)

        fun parse(text: String?): KeyChord? {
            val parts = text?.split("+") ?: return null
            val code = NAMED_KEYS.firstOrNull { keyName(it) == parts.last() } ?: return null
            val modifiers = parts.dropLast(1)
            return KeyChord(code, "Ctrl" in modifiers, "Alt" in modifiers, "Shift" in modifiers)
        }
    }
}

enum class ShortcutAction {
    TOGGLE_MONITORING, SHOW_HELP,
    TAB_1, TAB_2, TAB_3, TAB_4, TAB_5,
    PLAY_OR_STOP, NEXT, PREVIOUS, AUTOPLAY
}

/** Decides which action a key press stands for. Pure, so that every combination can be tested. */
object Shortcuts {
    private val TAB_ACTIONS = listOf(
        ShortcutAction.TAB_1, ShortcutAction.TAB_2, ShortcutAction.TAB_3, ShortcutAction.TAB_4, ShortcutAction.TAB_5
    )

    /**
     * Shortcuts that win over the focused control: they need Ctrl, Alt or a function key, which no
     * control uses. Checked before the key reaches the screen.
     */
    fun beforeFocus(chord: KeyChord, monitoring: KeyChord): ShortcutAction? = when {
        chord == monitoring -> ShortcutAction.TOGGLE_MONITORING
        chord.ctrl && !chord.alt && !chord.shift && chord.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_5 ->
            TAB_ACTIONS[chord.keyCode - KeyEvent.KEYCODE_1]
        else -> null
    }

    /**
     * Plain keys, used only when the focused control did not want them, so that letters typed into a
     * text field stay there.
     */
    fun afterFocus(chord: KeyChord, typedCharacter: Char?, isHistoryOpen: Boolean): ShortcutAction? = when {
        chord.ctrl || chord.alt -> null
        // By character: the key that produces "?" differs between keyboard layouts
        typedCharacter == '?' -> ShortcutAction.SHOW_HELP
        !isHistoryOpen || chord.shift -> null
        else -> when (chord.keyCode) {
            KeyEvent.KEYCODE_SPACE -> ShortcutAction.PLAY_OR_STOP
            KeyEvent.KEYCODE_N -> ShortcutAction.NEXT
            KeyEvent.KEYCODE_P -> ShortcutAction.PREVIOUS
            KeyEvent.KEYCODE_A -> ShortcutAction.AUTOPLAY
            else -> null
        }
    }
}
