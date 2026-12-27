package dev.agentterm.ui

import android.view.KeyEvent

/** Translates Android keys into the byte sequences an xterm-compatible terminal sends. */
object KeyEncoder {
    const val SHIFT = 1
    const val ALT = 2
    const val CTRL = 4

    /** Escape sequence for a non-printing key, or null if [keyCode] is not one. */
    fun special(keyCode: Int, mods: Int, appCursor: Boolean, kittyFlags: Int = 0): String? {
        val m = 1 + (if (mods and SHIFT != 0) 1 else 0) + (if (mods and ALT != 0) 2 else 0) + (if (mods and CTRL != 0) 4 else 0)
        if (kittyFlags != 0) {
            val kittyCode = when (keyCode) {
                KeyEvent.KEYCODE_ESCAPE -> 27
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 13
                KeyEvent.KEYCODE_TAB -> 9
                KeyEvent.KEYCODE_DEL -> 127
                KeyEvent.KEYCODE_FORWARD_DEL -> 57349
                KeyEvent.KEYCODE_INSERT -> 57348
                KeyEvent.KEYCODE_DPAD_LEFT -> 57350
                KeyEvent.KEYCODE_DPAD_RIGHT -> 57351
                KeyEvent.KEYCODE_DPAD_UP -> 57352
                KeyEvent.KEYCODE_DPAD_DOWN -> 57353
                KeyEvent.KEYCODE_PAGE_UP -> 57354
                KeyEvent.KEYCODE_PAGE_DOWN -> 57355
                KeyEvent.KEYCODE_MOVE_HOME -> 57356
                KeyEvent.KEYCODE_MOVE_END -> 57357
                KeyEvent.KEYCODE_F1 -> 57364
                KeyEvent.KEYCODE_F2 -> 57365
                KeyEvent.KEYCODE_F3 -> 57366
                KeyEvent.KEYCODE_F4 -> 57367
                KeyEvent.KEYCODE_F5 -> 57376
                KeyEvent.KEYCODE_F6 -> 57377
                KeyEvent.KEYCODE_F7 -> 57378
                KeyEvent.KEYCODE_F8 -> 57379
                KeyEvent.KEYCODE_F9 -> 57380
                KeyEvent.KEYCODE_F10 -> 57381
                KeyEvent.KEYCODE_F11 -> 57382
                KeyEvent.KEYCODE_F12 -> 57383
                else -> null
            }
            if (kittyCode != null) {
                val alternate = if (mods == 0) "" else ";${m}"
                return "\u001b[$kittyCode$alternate u".replace(" u", "u")
            }
        }
        fun cursorKey(c: Char) = if (m == 1) (if (appCursor) "\u001bO$c" else "\u001b[$c") else "\u001b[1;$m$c"
        fun tilde(n: Int) = if (m == 1) "\u001b[$n~" else "\u001b[$n;$m~"
        fun fnKey(c: Char) = if (m == 1) "\u001bO$c" else "\u001b[1;$m$c"
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> cursorKey('A')
            KeyEvent.KEYCODE_DPAD_DOWN -> cursorKey('B')
            KeyEvent.KEYCODE_DPAD_RIGHT -> cursorKey('C')
            KeyEvent.KEYCODE_DPAD_LEFT -> cursorKey('D')
            KeyEvent.KEYCODE_MOVE_HOME -> cursorKey('H')
            KeyEvent.KEYCODE_MOVE_END -> cursorKey('F')
            KeyEvent.KEYCODE_PAGE_UP -> tilde(5)
            KeyEvent.KEYCODE_PAGE_DOWN -> tilde(6)
            KeyEvent.KEYCODE_INSERT -> tilde(2)
            KeyEvent.KEYCODE_FORWARD_DEL -> tilde(3)
            KeyEvent.KEYCODE_F1 -> fnKey('P')
            KeyEvent.KEYCODE_F2 -> fnKey('Q')
            KeyEvent.KEYCODE_F3 -> fnKey('R')
            KeyEvent.KEYCODE_F4 -> fnKey('S')
            KeyEvent.KEYCODE_F5 -> tilde(15)
            KeyEvent.KEYCODE_F6 -> tilde(17)
            KeyEvent.KEYCODE_F7 -> tilde(18)
            KeyEvent.KEYCODE_F8 -> tilde(19)
            KeyEvent.KEYCODE_F9 -> tilde(20)
            KeyEvent.KEYCODE_F10 -> tilde(21)
            KeyEvent.KEYCODE_F11 -> tilde(23)
            KeyEvent.KEYCODE_F12 -> tilde(24)
            KeyEvent.KEYCODE_TAB -> when {
                mods and SHIFT != 0 -> "\u001b[Z"
                mods and ALT != 0 -> "\u001b\t"
                else -> "\t"
            }
            // Shift/Ctrl+Enter send LF: Codex and OpenCode both treat it as "insert newline".
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> when {
                mods and (SHIFT or CTRL) != 0 -> "\n"
                mods and ALT != 0 -> "\u001b\r"
                else -> "\r"
            }
            KeyEvent.KEYCODE_DEL -> when {
                mods and CTRL != 0 -> "\b"
                mods and ALT != 0 -> "\u001b\u007f"
                else -> "\u007f"
            }
            KeyEvent.KEYCODE_ESCAPE -> if (mods and ALT != 0) "\u001b\u001b" else "\u001b"
            else -> null
        }
    }

    /** Control-character equivalent of [cp] (Ctrl+A = 1 ...), or null if it has none. */
    fun ctrlCode(cp: Int): Int? = when (cp) {
        in 'a'.code..'z'.code -> cp - 96
        in 'A'.code..'Z'.code -> cp - 64
        '@'.code, ' '.code -> 0
        '['.code -> 27
        '\\'.code -> 28
        ']'.code -> 29
        '^'.code -> 30
        '_'.code -> 31
        '?'.code -> 127
        else -> null
    }

    /** Encodes a typed character with Ctrl/Alt applied. */
    fun text(cp: Int, mods: Int): String {
        return text(cp, mods, 0)
    }

    /** Encodes a typed character, optionally using Kitty keyboard protocol CSI sequences. */
    fun text(cp: Int, mods: Int, kittyFlags: Int): String {
        // Kitty flag 8 requests every printable key as CSI-u. Flag 1 alone
        // only disambiguates modified keys; ordinary text must remain text.
        val reportAllKeys = kittyFlags and 8 != 0
        val disambiguateModified = kittyFlags and 1 != 0 && mods != 0
        if (reportAllKeys || disambiguateModified) {
            val m = 1 + (if (mods and SHIFT != 0) 1 else 0) +
                (if (mods and ALT != 0) 2 else 0) + (if (mods and CTRL != 0) 4 else 0)
            val alternate = if (mods == 0) "" else ";$m"
            return "\u001b[$cp$alternate u".replace(" u", "u")
        }
        var s = String(Character.toChars(cp))
        if (mods and CTRL != 0) ctrlCode(cp)?.let { s = it.toChar().toString() }
        if (mods and ALT != 0) s = "\u001b$s"
        return s
    }
}
