package dev.clydevibe.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardShortcutBindingsTest {
    @Test fun parsesSupportedCtrlShortcuts() {
        assertEquals(
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_E, true),
            KeyboardShortcutBindings.parse("Ctrl+Shift+E"),
        )
        assertEquals(
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_TAB, false),
            KeyboardShortcutBindings.parse("CTRL+TAB"),
        )
        assertEquals(
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_MINUS, false),
            KeyboardShortcutBindings.parse("Ctrl+-"),
        )
        assertEquals(
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_EQUALS, false),
            KeyboardShortcutBindings.parse("Ctrl+Plus"),
        )
        assertEquals(
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_EQUALS, false),
            KeyboardShortcutBindings.parse("Ctrl+Shift+Equals"),
        )
        assertNull(KeyboardShortcutBindings.parse("Alt+F4"))
        assertNull(KeyboardShortcutBindings.parse("Ctrl+Shift+Alt+E"))
        assertNull(KeyboardShortcutBindings.parse("Ctrl+Enter"))
    }

    @Test fun defaultsPreserveExistingShortcutAssignments() {
        val defaults = KeyboardShortcutBindings.defaults()
        assertEquals(KeyEvent.KEYCODE_TAB, defaults.getValue(KeyboardShortcutBindings.Action.NEXT_SESSION).keyCode)
        assertTrue(defaults.getValue(KeyboardShortcutBindings.Action.PREVIOUS_SESSION).shift)
        assertEquals(KeyEvent.KEYCODE_E, defaults.getValue(KeyboardShortcutBindings.Action.OPEN_IDE).keyCode)
        assertEquals(KeyEvent.KEYCODE_W, defaults.getValue(KeyboardShortcutBindings.Action.CLOSE_SESSION).keyCode)
    }

    @Test fun rejectsConflictingAndReservedAssignments() {
        val current = KeyboardShortcutBindings.defaults()
        val conflict = KeyboardShortcutBindings.validate(
            KeyboardShortcutBindings.Action.OPEN_IDE,
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_TAB, false),
            current,
        )
        assertNotNull(conflict)
        val reserved = KeyboardShortcutBindings.validate(
            KeyboardShortcutBindings.Action.OPEN_IDE,
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_TAB, true),
            current,
        )
        assertNotNull(reserved)
        val sessionNumber = KeyboardShortcutBindings.validate(
            KeyboardShortcutBindings.Action.OPEN_IDE,
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_1, false),
            current,
        )
        assertNotNull(sessionNumber)
        assertNull(KeyboardShortcutBindings.validate(
            KeyboardShortcutBindings.Action.OPEN_IDE,
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_Q, true),
            current,
        ))
    }

    @Test fun ignoresInvalidOrDuplicateStoredBindings() {
        val loaded = KeyboardShortcutBindings.load { action ->
            when (action) {
                KeyboardShortcutBindings.Action.OPEN_IDE -> "Ctrl+Shift+Q"
                KeyboardShortcutBindings.Action.NEW_SESSION -> "Ctrl+Shift+Q"
                KeyboardShortcutBindings.Action.SETTINGS -> "Alt+F4"
                else -> null
            }
        }
        assertEquals(
            KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_Q, true),
            loaded.getValue(KeyboardShortcutBindings.Action.OPEN_IDE),
        )
        assertFalse(
            loaded.getValue(KeyboardShortcutBindings.Action.NEW_SESSION) ==
                KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_Q, true),
        )
        assertEquals(
            KeyboardShortcutBindings.defaults().getValue(KeyboardShortcutBindings.Action.SETTINGS),
            loaded.getValue(KeyboardShortcutBindings.Action.SETTINGS),
        )
    }
    @Test fun restoresReassignedDefaultsRegardlessOfActionOrder() {
        val edited = KeyboardShortcutBindings.defaults().toMutableMap()
        val openIde = KeyboardShortcutBindings.Action.OPEN_IDE
        val newSession = KeyboardShortcutBindings.Action.NEW_SESSION
        edited[newSession] = KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_Q, true)
        edited[openIde] = KeyboardShortcutBindings.Binding(KeyEvent.KEYCODE_N, true)
        assertEquals(edited, KeyboardShortcutBindings.load { edited[it]?.display() })
    }

    @Test fun restoresSwappedBindingsAndRepairsCascadingCorruption() {
        val defaults = KeyboardShortcutBindings.defaults()
        val openIde = KeyboardShortcutBindings.Action.OPEN_IDE
        val newSession = KeyboardShortcutBindings.Action.NEW_SESSION
        val agentCenter = KeyboardShortcutBindings.Action.OPEN_AGENT_CENTER
        val swapped = defaults.toMutableMap().apply {
            this[openIde] = defaults.getValue(newSession)
            this[newSession] = defaults.getValue(openIde)
        }
        assertEquals(swapped, KeyboardShortcutBindings.load { swapped[it]?.display() })
        val repaired = KeyboardShortcutBindings.load { action ->
            when (action) {
                openIde -> defaults.getValue(newSession).display()
                newSession -> defaults.getValue(agentCenter).display()
                else -> null
            }
        }
        assertEquals(defaults, repaired)
        assertEquals(repaired.size, repaired.values.toSet().size)
    }
}
