package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class TerminalContextMenuTest {
    @Test fun offersOnlyValidContextActions() {
        val bare = TerminalContextMenu.actions(TerminalContextMenu.State(false, false))
        assertEquals(listOf(
            TerminalContextMenu.Action.SELECT_ALL,
            TerminalContextMenu.Action.FIND_OUTPUT,
            TerminalContextMenu.Action.BOOKMARK,
            TerminalContextMenu.Action.EXPORT_TRANSCRIPT,
            TerminalContextMenu.Action.CLOSE_SESSION,
        ), bare)
        assertFalse(bare.contains(TerminalContextMenu.Action.SPLIT_PANE))
        assertTrue(TerminalContextMenu.Action.SPLIT_PANE in TerminalContextMenu.actions(
            TerminalContextMenu.State(false, false, canSplit = true)
        ))
        assertFalse(bare.contains(TerminalContextMenu.Action.COPY))
        assertFalse(bare.contains(TerminalContextMenu.Action.CAPTURE_TASK))
        assertFalse(bare.contains(TerminalContextMenu.Action.PASTE))
        assertFalse(bare.contains(TerminalContextMenu.Action.OPEN_LINK))

        val rich = TerminalContextMenu.actions(
            TerminalContextMenu.State(true, true, "https://example.com/a", canSplit = false)
        )
        assertEquals(listOf(
            TerminalContextMenu.Action.COPY,
            TerminalContextMenu.Action.PASTE,
            TerminalContextMenu.Action.SELECT_ALL,
            TerminalContextMenu.Action.SHARE,
            TerminalContextMenu.Action.CAPTURE_TASK,
            TerminalContextMenu.Action.OPEN_LINK,
            TerminalContextMenu.Action.FIND_OUTPUT,
            TerminalContextMenu.Action.BOOKMARK,
            TerminalContextMenu.Action.EXPORT_TRANSCRIPT,
            TerminalContextMenu.Action.CLOSE_SESSION,
        ), rich)
        assertTrue(rich.size <= 10)
    }

    @Test fun excludesActionsWithNoHandler() {
        val supported = setOf(TerminalContextMenu.Action.SELECT_ALL, TerminalContextMenu.Action.FIND_OUTPUT)
        assertEquals(supported.toList(), TerminalContextMenu.actions(
            TerminalContextMenu.State(true, true, "https://example.com", supportedActions = supported)
        ))
    }

    @Test fun splitRequiresBothCapabilityAndHandler() {
        val supportedWithoutSplit = setOf(
            TerminalContextMenu.Action.SELECT_ALL,
            TerminalContextMenu.Action.FIND_OUTPUT,
            TerminalContextMenu.Action.CLOSE_SESSION,
        )
        val noSplit = TerminalContextMenu.actions(
            TerminalContextMenu.State(false, false, supportedActions = supportedWithoutSplit, canSplit = true)
        )
        assertFalse(noSplit.contains(TerminalContextMenu.Action.SPLIT_PANE))

        val supportedWithSplit = supportedWithoutSplit + TerminalContextMenu.Action.SPLIT_PANE
        val withSplit = TerminalContextMenu.actions(
            TerminalContextMenu.State(false, false, supportedActions = supportedWithSplit, canSplit = true)
        )
        assertTrue(withSplit.contains(TerminalContextMenu.Action.SPLIT_PANE))
        assertFalse(TerminalContextMenu.Action.SPLIT_PANE in TerminalContextMenu.actions(
            TerminalContextMenu.State(false, false, supportedActions = supportedWithSplit, canSplit = false)
        ))
    }

    @Test fun rejectsUnsafeLinkSchemes() {
        assertFalse(runCatching {
            TerminalContextMenu.State(false, false, "file:///etc/passwd")
        }.isSuccess)
        assertFalse(runCatching {
            TerminalContextMenu.State(false, false, "javascript:alert(1)")
        }.isSuccess)
    }

    @Test fun everyActionHasALabel() {
        TerminalContextMenu.Action.values().forEach {
            assertTrue(TerminalContextMenu.label(it).isNotBlank())
        }
    }
}
