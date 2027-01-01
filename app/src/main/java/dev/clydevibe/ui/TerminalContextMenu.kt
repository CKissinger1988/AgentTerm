package dev.clydevibe.ui

/**
 * Pure policy for the hardware-mouse secondary-click terminal menu. Actions are
 * context-sensitive (selection, clipboard, URL under pointer, split availability)
 * and stay bounded to a compact list suitable for phones and DeX windows.
 */
object TerminalContextMenu {
    enum class Action {
        COPY, PASTE, SELECT_ALL, SHARE, CAPTURE_TASK, OPEN_LINK, FIND_OUTPUT, BOOKMARK,
        EXPORT_TRANSCRIPT, SPLIT_PANE, CLOSE_SESSION
    }

    data class State(
        val hasSelection: Boolean,
        val hasClipboard: Boolean,
        val link: String? = null,
        val canSplit: Boolean = false,
        val supportedActions: Set<Action> = Action.entries.toSet(),
    ) {
        init {
            require(link == null || link.startsWith("https://") || link.startsWith("http://")) {
                "Only http(s) links can be offered in the terminal context menu."
            }
        }
    }

    fun label(action: Action): String = when (action) {
        Action.COPY -> "Copy"
        Action.PASTE -> "Paste"
        Action.SELECT_ALL -> "Select all"
        Action.SHARE -> "Share"
        Action.CAPTURE_TASK -> "Capture as task…"
        Action.OPEN_LINK -> "Open link…"
        Action.FIND_OUTPUT -> "Find in output…"
        Action.BOOKMARK -> "Bookmark here…"
        Action.EXPORT_TRANSCRIPT -> "Save transcript…"
        Action.SPLIT_PANE -> "Split terminal…"
        Action.CLOSE_SESSION -> "Close session…"
    }

    /** Always includes selection/navigation essentials; adds contextual items only when valid. */
    fun actions(state: State): List<Action> = buildList {
        if (state.hasSelection) add(Action.COPY)
        if (state.hasClipboard) add(Action.PASTE)
        add(Action.SELECT_ALL)
        if (state.hasSelection) { add(Action.SHARE); add(Action.CAPTURE_TASK) }
        if (state.link != null) add(Action.OPEN_LINK)
        add(Action.FIND_OUTPUT)
        add(Action.BOOKMARK)
        add(Action.EXPORT_TRANSCRIPT)
        if (state.canSplit) add(Action.SPLIT_PANE)
        add(Action.CLOSE_SESSION)
    }.filter { it in state.supportedActions }
}
