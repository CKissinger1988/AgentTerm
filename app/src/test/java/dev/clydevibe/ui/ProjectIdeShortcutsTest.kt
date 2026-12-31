package dev.clydevibe.ui

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class ProjectIdeShortcutsTest {
    private fun resolve(key: Int, ctrl: Boolean = true, shift: Boolean = false,
                        alt: Boolean = false, meta: Boolean = false, action: Int = KeyEvent.ACTION_DOWN,
                        repeat: Int = 0) = ProjectIdeShortcuts.resolve(key, ctrl, shift, alt, meta, action, repeat)

    @Test fun allExistingChordsExecuteOnlyOnInitialDown() {
        val actions = mapOf(
            (KeyEvent.KEYCODE_P to true) to ProjectIdeShortcuts.Action.COMMAND_PALETTE,
            (KeyEvent.KEYCODE_TAB to true) to ProjectIdeShortcuts.Action.PREVIOUS_TAB,
            (KeyEvent.KEYCODE_W to true) to ProjectIdeShortcuts.Action.LEAVE_IDE,
            (KeyEvent.KEYCODE_S to false) to ProjectIdeShortcuts.Action.SAVE,
            (KeyEvent.KEYCODE_P to false) to ProjectIdeShortcuts.Action.QUICK_OPEN,
            (KeyEvent.KEYCODE_F to false) to ProjectIdeShortcuts.Action.FIND,
            (KeyEvent.KEYCODE_W to false) to ProjectIdeShortcuts.Action.CLOSE_TAB,
            (KeyEvent.KEYCODE_TAB to false) to ProjectIdeShortcuts.Action.NEXT_TAB,
            (KeyEvent.KEYCODE_GRAVE to false) to ProjectIdeShortcuts.Action.SHELL,
            (KeyEvent.KEYCODE_B to false) to ProjectIdeShortcuts.Action.BUILD,
        )
        for ((chord, expected) in actions) {
            assertEquals(ProjectIdeShortcuts.Decision(expected, true), resolve(chord.first, shift = chord.second))
            assertEquals(ProjectIdeShortcuts.Decision(expected, false), resolve(chord.first, shift = chord.second, repeat = 1))
            assertEquals(ProjectIdeShortcuts.Decision(expected, false), resolve(chord.first, shift = chord.second, repeat = 20))
            assertNull(resolve(chord.first, shift = chord.second, action = KeyEvent.ACTION_UP))
        }
        assertEquals(ProjectIdeShortcuts.Decision(ProjectIdeShortcuts.Action.PREVIEW, true), resolve(KeyEvent.KEYCODE_F5, ctrl = false))
        assertEquals(ProjectIdeShortcuts.Decision(ProjectIdeShortcuts.Action.PREVIEW, false), resolve(KeyEvent.KEYCODE_F5, ctrl = false, repeat = 1))
    }

    @Test fun ordinaryInputAndSystemChordsAreNotIntercepted() {
        assertNull(resolve(KeyEvent.KEYCODE_B, ctrl = false, repeat = 2))
        assertNull(resolve(KeyEvent.KEYCODE_B, ctrl = true, alt = true))
        assertNull(resolve(KeyEvent.KEYCODE_W, ctrl = true, meta = true))
        assertNull(resolve(KeyEvent.KEYCODE_F5, ctrl = false, alt = true))
        assertNull(resolve(KeyEvent.KEYCODE_A, ctrl = true))
        assertNull(resolve(KeyEvent.KEYCODE_B, shift = true))
    }
}
