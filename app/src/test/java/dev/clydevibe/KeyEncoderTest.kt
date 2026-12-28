package dev.clydevibe

import android.view.KeyEvent
import dev.clydevibe.ui.KeyEncoder
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyEncoderTest {
    private fun k(code: Int, mods: Int = 0, app: Boolean = false, kittyFlags: Int = 0) =
        KeyEncoder.special(code, mods, app, kittyFlags)

    @Test fun arrowsNormalAndApplicationMode() {
        assertEquals("\u001b[A", k(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals("\u001bOA", k(KeyEvent.KEYCODE_DPAD_UP, app = true))
        assertEquals("\u001b[1;5C", k(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEncoder.CTRL))
        assertEquals("\u001b[1;2D", k(KeyEvent.KEYCODE_DPAD_LEFT, KeyEncoder.SHIFT, app = true))
        assertEquals("\u001b[1;3B", k(KeyEvent.KEYCODE_DPAD_DOWN, KeyEncoder.ALT))
    }

    @Test fun navigationAndFunctionKeys() {
        assertEquals("\u001b[5~", k(KeyEvent.KEYCODE_PAGE_UP))
        assertEquals("\u001b[3~", k(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals("\u001b[H", k(KeyEvent.KEYCODE_MOVE_HOME))
        assertEquals("\u001bOP", k(KeyEvent.KEYCODE_F1))
        assertEquals("\u001b[15~", k(KeyEvent.KEYCODE_F5))
        assertEquals("\u001b[24;2~", k(KeyEvent.KEYCODE_F12, KeyEncoder.SHIFT))
    }

    @Test fun enterTabBackspaceEscape() {
        assertEquals("\r", k(KeyEvent.KEYCODE_ENTER))
        assertEquals("\n", k(KeyEvent.KEYCODE_ENTER, KeyEncoder.SHIFT))
        assertEquals("\u001b\r", k(KeyEvent.KEYCODE_ENTER, KeyEncoder.ALT))
        assertEquals("\t", k(KeyEvent.KEYCODE_TAB))
        assertEquals("\u001b[Z", k(KeyEvent.KEYCODE_TAB, KeyEncoder.SHIFT))
        assertEquals("\u007f", k(KeyEvent.KEYCODE_DEL))
        assertEquals("\u001b", k(KeyEvent.KEYCODE_ESCAPE))
    }

    @Test fun printableKeysAreNotSpecial() {
        assertEquals(null, k(KeyEvent.KEYCODE_A))
    }

    @Test fun textWithModifiers() {
        assertEquals("a", KeyEncoder.text('a'.code, 0))
        assertEquals("\u0003", KeyEncoder.text('c'.code, KeyEncoder.CTRL))
        assertEquals("\u0003", KeyEncoder.text('C'.code, KeyEncoder.CTRL))
        assertEquals("\u001bx", KeyEncoder.text('x'.code, KeyEncoder.ALT))
        assertEquals("\u001b\u0004", KeyEncoder.text('d'.code, KeyEncoder.ALT or KeyEncoder.CTRL))
        assertEquals("é", KeyEncoder.text('é'.code, 0))
        assertEquals("😀", KeyEncoder.text(0x1F600, 0))
        assertEquals("\u0000", KeyEncoder.text(' '.code, KeyEncoder.CTRL))
        assertEquals("\u001b", KeyEncoder.text('['.code, KeyEncoder.CTRL))
    }

    @Test fun kittySpecialAndTextEncoding() {
        assertEquals("\u001b[13u", k(KeyEvent.KEYCODE_ENTER, kittyFlags = 1))
        assertEquals("\u001b[13;5u", k(KeyEvent.KEYCODE_ENTER, KeyEncoder.CTRL, kittyFlags = 1))
        assertEquals("\u001b[57352u", k(KeyEvent.KEYCODE_DPAD_UP, kittyFlags = 1))
        assertEquals("a", KeyEncoder.text('a'.code, 0, 1))
        assertEquals("\u001b[97;5u", KeyEncoder.text('a'.code, KeyEncoder.CTRL, 1))
        assertEquals("\u001b[97u", KeyEncoder.text('a'.code, 0, 8))
        assertEquals("\u001bx", KeyEncoder.text('x'.code, KeyEncoder.ALT, 0))
        assertEquals("\u001b[120;3u", KeyEncoder.text('x'.code, KeyEncoder.ALT, 1))
        assertEquals("\u001b[13;2u", k(KeyEvent.KEYCODE_ENTER, KeyEncoder.SHIFT, kittyFlags = 1))
    }
}
