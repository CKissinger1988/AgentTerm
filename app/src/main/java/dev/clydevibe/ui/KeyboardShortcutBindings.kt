package dev.clydevibe.ui

import android.view.KeyEvent

/** User-configurable Ctrl-based IDE shortcuts with collision-safe parsing and defaults. */
internal object KeyboardShortcutBindings {
    enum class Action(
        val label: String,
        val defaultKeyCode: Int,
        val defaultShift: Boolean = false,
    ) {
        NEXT_SESSION("Next session", KeyEvent.KEYCODE_TAB),
        PREVIOUS_SESSION("Previous session", KeyEvent.KEYCODE_TAB, true),
        OPEN_IDE("Open project IDE", KeyEvent.KEYCODE_E, true),
        NEW_SESSION("New default session", KeyEvent.KEYCODE_N, true),
        OPEN_AGENT_CENTER("Agent operations center", KeyEvent.KEYCODE_P, true),
        VOICE_DICTATION("Voice dictation", KeyEvent.KEYCODE_V, true),
        SETTINGS("Settings", KeyEvent.KEYCODE_S, true),
        CLOSE_SESSION("Close current session", KeyEvent.KEYCODE_W, true),
        FONT_INCREASE("Increase terminal text", KeyEvent.KEYCODE_EQUALS),
        FONT_DECREASE("Decrease terminal text", KeyEvent.KEYCODE_MINUS),
    }

    data class Binding(val keyCode: Int, val shift: Boolean) {
        fun matches(event: KeyEvent): Boolean =
            event.action == KeyEvent.ACTION_DOWN &&
                event.repeatCount == 0 &&
                event.isCtrlPressed &&
                !event.isAltPressed &&
                !event.isMetaPressed &&
                (event.keyCode == keyCode ||
                    (keyCode == KeyEvent.KEYCODE_EQUALS && event.keyCode == KeyEvent.KEYCODE_PLUS)) &&
                (keyCode == KeyEvent.KEYCODE_EQUALS || event.isShiftPressed == shift)

        fun display(): String = buildString {
            append("Ctrl + ")
            if (shift) append("Shift + ")
            append(keyName(keyCode))
        }
    }

    fun defaults(): Map<Action, Binding> = Action.values().associateWith {
        Binding(it.defaultKeyCode, it.defaultShift)
    }

    fun load(read: (Action) -> String?): Map<Action, Binding> {
        val defaults = defaults()
        // Resolve the complete saved mapping first, rather than checking each entry
        // against defaults that another saved entry may have already freed.
        val result = Action.values().associateWith { action ->
            read(action)?.let(::parse)?.takeIf { validate(action, it, emptyMap()) == null }
                ?: defaults.getValue(action)
        }.toMutableMap()

        // Repair conflicting/corrupt preferences deterministically. An action using
        // its own default wins; otherwise the first action wins. Every repair
        // restores at least one non-default entry, so even cascading conflicts end.
        while (true) {
            val conflicts = result.entries.groupBy { it.value }.values.filter { it.size > 1 }
            if (conflicts.isEmpty()) return result
            for (group in conflicts) {
                val winner = group.firstOrNull { defaults.getValue(it.key) == it.value } ?: group.first()
                for (entry in group) {
                    if (entry.key != winner.key) result[entry.key] = defaults.getValue(entry.key)
                }
            }
        }
    }

    fun parse(raw: String): Binding? {
        val parts = raw.trim().uppercase().split('+').map(String::trim).filter(String::isNotEmpty)
        if (parts.size !in 2..3 || parts.first() != "CTRL") return null
        val shift = parts.size == 3 && parts[1] == "SHIFT"
        if (parts.size == 3 && !shift) return null
        val key = parts.last()
        val code = when {
            key.length == 1 && key[0] in 'A'..'Z' -> KeyEvent.KEYCODE_A + (key[0] - 'A')
            key.length == 1 && key[0] in '1'..'9' -> KeyEvent.KEYCODE_1 + (key[0] - '1')
            key == "0" -> KeyEvent.KEYCODE_0
            key == "TAB" -> KeyEvent.KEYCODE_TAB
            key in setOf("=", "PLUS", "EQUALS") -> KeyEvent.KEYCODE_EQUALS
            key in setOf("-", "MINUS") -> KeyEvent.KEYCODE_MINUS
            else -> return null
        }
        return Binding(code, if (code == KeyEvent.KEYCODE_EQUALS) false else shift)
    }

    fun validate(action: Action, binding: Binding, current: Map<Action, Binding>): String? {
        if (binding.keyCode == KeyEvent.KEYCODE_TAB && action !in setOf(Action.NEXT_SESSION, Action.PREVIOUS_SESSION)) {
            return "Ctrl+Tab is reserved for switching sessions."
        }
        if (!binding.shift && binding.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9) {
            return "Ctrl+1–9 is reserved for direct session switching."
        }
        val conflict = current.entries.firstOrNull { it.key != action && it.value == binding }
        return conflict?.let { "That shortcut is already assigned to " + it.key.label + "." }
    }

    private fun keyName(code: Int): String = when {
        code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (code - KeyEvent.KEYCODE_A)).toString()
        code in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> ('1' + (code - KeyEvent.KEYCODE_1)).toString()
        code == KeyEvent.KEYCODE_0 -> "0"
        code == KeyEvent.KEYCODE_TAB -> "Tab"
        code == KeyEvent.KEYCODE_EQUALS -> "Plus"
        code == KeyEvent.KEYCODE_MINUS -> "-"
        else -> "Key $code"
    }
}
