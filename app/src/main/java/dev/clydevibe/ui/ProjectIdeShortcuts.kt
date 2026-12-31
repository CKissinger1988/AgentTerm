package dev.clydevibe.ui

import android.view.KeyEvent

/** Resolve only IDE chords; ordinary editing and terminal input keep their own key handling. */
internal object ProjectIdeShortcuts {
    enum class Action { COMMAND_PALETTE, PREVIOUS_TAB, LEAVE_IDE, SAVE, QUICK_OPEN, FIND, CLOSE_TAB, NEXT_TAB, SHELL, BUILD, PREVIEW }
    data class Decision(val action: Action, val execute: Boolean)

    fun resolve(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean, meta: Boolean,
                eventAction: Int, repeatCount: Int): Decision? {
        // AltGr and system chords are not IDE Ctrl shortcuts. Keep normal key dispatch intact.
        if (alt || meta || eventAction != KeyEvent.ACTION_DOWN) return null
        val action = when {
            keyCode == KeyEvent.KEYCODE_F5 -> Action.PREVIEW
            ctrl && shift -> when (keyCode) {
                KeyEvent.KEYCODE_P -> Action.COMMAND_PALETTE
                KeyEvent.KEYCODE_TAB -> Action.PREVIOUS_TAB
                KeyEvent.KEYCODE_W -> Action.LEAVE_IDE
                else -> null
            }
            ctrl -> when (keyCode) {
                KeyEvent.KEYCODE_S -> Action.SAVE
                KeyEvent.KEYCODE_P -> Action.QUICK_OPEN
                KeyEvent.KEYCODE_F -> Action.FIND
                KeyEvent.KEYCODE_W -> Action.CLOSE_TAB
                KeyEvent.KEYCODE_TAB -> Action.NEXT_TAB
                KeyEvent.KEYCODE_GRAVE -> Action.SHELL
                KeyEvent.KEYCODE_B -> Action.BUILD
                else -> null
            }
            else -> null
        } ?: return null
        // Consume repeat downs of recognized chords without repeating side effects or leaking to the default handler.
        return Decision(action, repeatCount == 0)
    }
}
