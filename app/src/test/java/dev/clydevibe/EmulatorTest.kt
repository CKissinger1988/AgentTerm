package dev.clydevibe

import dev.clydevibe.term.TerminalEmulator
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_BOLD
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_UNDERLINE
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_WIDE_TAIL
import dev.clydevibe.term.TerminalEmulator.Companion.COLOR_PALETTE
import dev.clydevibe.term.TerminalEmulator.Companion.COLOR_RGB
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmulatorTest {
    private class Fx : TerminalEmulator.Host {
        val out = java.io.ByteArrayOutputStream()
        var title: String? = null
        var clip: String? = null
        var url: String? = null
        var bells = 0
        override fun write(data: ByteArray) { out.write(data) }
        override fun onTitleChanged(title: String) { this.title = title }
        override fun onBell() { bells++ }
        override fun onClipboardSet(text: String) { clip = text }
        override fun onOpenUrl(url: String) { this.url = url }
        fun sent(): String = String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun term(cols: Int = 20, rows: Int = 5, scrollback: Int = 100): Pair<TerminalEmulator, Fx> {
        val fx = Fx()
        return Pair(TerminalEmulator(cols, rows, scrollback, fx), fx)
    }

    private fun TerminalEmulator.feed(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        process(b, 0, b.size)
    }

    /** Visible screen as trimmed lines. */
    private fun TerminalEmulator.screen(): List<String> {
        val base = totalLines() - rows
        return (0 until rows).map { y ->
            val sb = StringBuilder()
            lineAt(base + y).text(0, cols, sb)
            sb.toString().trimEnd()
        }
    }

    @Test fun plainTextAndNewlines() {
        val (t, _) = term()
        t.feed("hello\r\nworld")
        assertEquals(listOf("hello", "world", "", "", ""), t.screen())
        assertEquals(5, t.cursorX); assertEquals(1, t.cursorY)
    }

    @Test fun autowrapMarksRowWrapped() {
        val (t, _) = term(cols = 5)
        t.feed("abcdefgh")
        assertEquals(listOf("abcde", "fgh", "", "", ""), t.screen())
        assertTrue(t.lineAt(t.totalLines() - t.rows).wrapped)
        assertEquals("abcdefgh", t.getText(t.totalLines() - t.rows, 0, t.totalLines() - t.rows + 1, 4))
    }

    @Test fun deferredWrapDoesNotScrollEarly() {
        val (t, _) = term(cols = 5, rows = 2)
        t.feed("abcde")            // exactly fills the row; cursor stays pending
        assertEquals(0, t.cursorY)
        t.feed("f")
        assertEquals(1, t.cursorY)
    }

    @Test fun sgrColorsAndAttributes() {
        val (t, _) = term()
        t.feed("\u001b[1;4;31mA\u001b[0m\u001b[38;5;200mB\u001b[48;2;10;20;30mC\u001b[39;49mD")
        val r = t.lineAt(t.totalLines() - t.rows)
        assertEquals(COLOR_PALETTE or 1, r.fg[0])
        assertEquals(ATTR_BOLD or ATTR_UNDERLINE, r.at[0].toInt())
        assertEquals(COLOR_PALETTE or 200, r.fg[1])
        assertEquals(0, r.at[1].toInt())
        assertEquals(COLOR_RGB or (10 shl 16) or (20 shl 8) or 30, r.bg[2])
        assertEquals(0, r.fg[3]); assertEquals(0, r.bg[3])
    }

    @Test fun sgrTruecolorColonForms() {
        val (t, _) = term()
        t.feed("\u001b[38:2::255:128:0mX\u001b[38:2:1:2:3mY\u001b[38;2;7;8;9mZ")
        val r = t.lineAt(t.totalLines() - t.rows)
        assertEquals(COLOR_RGB or (255 shl 16) or (128 shl 8), r.fg[0])
        assertEquals(COLOR_RGB or (1 shl 16) or (2 shl 8) or 3, r.fg[1])
        assertEquals(COLOR_RGB or (7 shl 16) or (8 shl 8) or 9, r.fg[2])
    }

    @Test fun cursorMovementAndErase() {
        val (t, _) = term()
        t.feed("aaaaa\r\nbbbbb\r\nccccc")
        t.feed("\u001b[2;3H")          // row 2, col 3
        t.feed("X")
        t.feed("\u001b[K")             // erase to end of line
        assertEquals("bbX", t.screen()[1])
        t.feed("\u001b[1;1H\u001b[2J")
        assertEquals(listOf("", "", "", "", ""), t.screen())
    }

    @Test fun insertDeleteChars() {
        val (t, _) = term()
        t.feed("abcdef\u001b[1;3H\u001b[2@")
        assertEquals("ab  cdef", t.screen()[0])
        t.feed("\u001b[2P")
        assertEquals("abcdef", t.screen()[0])
    }

    @Test fun scrollbackCollectsLines() {
        val (t, _) = term(cols = 10, rows = 3)
        for (i in 1..6) t.feed("line$i\r\n")
        assertEquals(listOf("line5", "line6", ""), t.screen())
        assertEquals(4, t.historySize())
        assertEquals("line1", t.getText(0, 0, 0, 9))
        assertEquals(4L, t.totalPushed)
    }

    @Test fun scrollRegionKeepsOutsideLines() {
        val (t, _) = term(cols = 10, rows = 5)
        t.feed("H\r\n1\r\n2\r\n3\r\nF")
        t.feed("\u001b[2;4r")           // region rows 2..4
        t.feed("\u001b[4;1H\n\n")       // two line feeds at region bottom
        val s = t.screen()
        assertEquals("H", s[0]); assertEquals("F", s[4])
        assertEquals(0, t.historySize())   // partial regions never feed history
    }

    @Test fun insertAndDeleteLines() {
        val (t, _) = term(cols = 6, rows = 4)
        t.feed("a\r\nb\r\nc\r\nd\u001b[2;1H\u001b[L")
        assertEquals(listOf("a", "", "b", "c"), t.screen())
        t.feed("\u001b[M")
        assertEquals(listOf("a", "b", "c", ""), t.screen())
    }

    @Test fun alternateScreenRestoresMain() {
        val (t, _) = term()
        t.feed("keep me")
        t.feed("\u001b[?1049h")
        assertTrue(t.altScreen)
        t.feed("\u001b[2J\u001b[Hfullscreen")
        assertEquals("fullscreen", t.screen()[0])
        t.feed("\u001b[?1049l")
        assertEquals("keep me", t.screen()[0])
        assertEquals(7, t.cursorX)
    }

    @Test fun wideCharactersOccupyTwoCells() {
        val (t, _) = term(cols = 6)
        t.feed("a世b")
        val r = t.lineAt(t.totalLines() - t.rows)
        assertEquals('世'.code, r.ch[1])
        assertTrue((r.at[2].toInt() and ATTR_WIDE_TAIL) != 0)
        assertEquals('b'.code, r.ch[3])
        assertEquals(4, t.cursorX)
        assertEquals("a世b", t.screen()[0])
    }

    @Test fun utf8SplitAcrossChunks() {
        val (t, _) = term()
        val bytes = "é€😀".toByteArray(Charsets.UTF_8)
        for (b in bytes) t.process(byteArrayOf(b), 0, 1)
        assertEquals("é€😀", t.screen()[0])
    }

    @Test fun combiningMarksComposeWithBaseCharacter() {
        val (t, _) = term()
        t.feed("e\u0301x")
        assertEquals("éx", t.screen()[0])
        assertEquals(2, t.cursorX)
    }

    @Test fun zwjEmojiSequencesStayInOneCell() {
        val (t, _) = term(cols = 10)
        t.feed("👩\u200d💻")
        assertEquals("👩‍💻", t.screen()[0])
        assertEquals(2, t.cursorX)
    }

    @Test fun kittyKeyboardProtocolQuerySetPushAndPop() {
        val (t, fx) = term()
        t.feed("\u001b[?u")
        assertEquals("\u001b[?0u", fx.sent())

        t.feed("\u001b[>3u")
        assertEquals(1, t.keyboardProtocol) // Only implemented flags are reported as active.
        t.feed("\u001b[?u")
        assertEquals("\u001b[?0u\u001b[?1u", fx.sent())

        t.feed("\u001b[=9u")
        assertEquals(9, t.keyboardProtocol)
        t.feed("\u001b[=8;3u")
        assertEquals(1, t.keyboardProtocol)
        t.feed("\u001b[<1u")
        assertEquals(0, t.keyboardProtocol)
    }

    @Test fun cursorPositionReport() {
        val (t, fx) = term()
        t.feed("\u001b[3;7H\u001b[6n")
        assertEquals("\u001b[3;7R", fx.sent())
    }

    @Test fun deviceAttributesAndVersion() {
        val (t, fx) = term()
        t.feed("\u001b[c")
        assertTrue(fx.sent().startsWith("\u001b[?62;"))
        fx.out.reset()
        t.feed("\u001b[>q")
        assertTrue(fx.sent().contains("clydevibe"))
    }

    @Test fun kittyKeyboardQueryAnswersAndDa1Answers() {
        // crossterm sends CSI ? u followed by CSI c and can detect Kitty support from the response.
        val (t, fx) = term()
        t.feed("\u001b[?u\u001b[c")
        assertTrue(fx.sent().startsWith("\u001b[?0u"))
        assertTrue(fx.sent().contains("\u001b[?62;"))
        assertEquals(2, Regex("\u001b\\[").findAll(fx.sent()).count())
    }

    @Test fun decrqmReportsModeState() {
        val (t, fx) = term()
        t.feed("\u001b[?2004\$p")
        assertEquals("\u001b[?2004;2\$y", fx.sent())
        fx.out.reset()
        t.feed("\u001b[?2004h\u001b[?2004\$p")
        assertEquals("\u001b[?2004;1\$y", fx.sent())
        fx.out.reset()
        t.feed("\u001b[?9999\$p")
        assertEquals("\u001b[?9999;0\$y", fx.sent())
    }

    @Test fun colorQueriesAnswerWithTheme() {
        val (t, fx) = term()
        t.feed("\u001b]11;?\u0007")
        assertEquals("\u001b]11;rgb:0e0e/1111/1616\u0007", fx.sent())
        fx.out.reset()
        t.feed("\u001b]10;?\u001b\\")
        assertTrue(fx.sent().endsWith("\u001b\\"))
        fx.out.reset()
        t.feed("\u001b]4;1;rgb:ff/00/00\u0007\u001b]4;1;?\u0007")
        assertEquals("\u001b]4;1;rgb:ffff/0000/0000\u0007", fx.sent())
    }

    @Test fun titleClipboardAndOpenUrlCallbacks() {
        val (t, fx) = term()
        t.feed("\u001b]2;my title\u0007")
        assertEquals("my title", fx.title)
        t.feed("\u001b]52;c;aGVsbG8=\u0007")
        assertEquals("hello", fx.clip)
        t.feed("\u001b]9999;open;https://example.com/x?y=1\u0007")
        assertEquals("https://example.com/x?y=1", fx.url)
        t.feed("\u0007")
        assertEquals(1, fx.bells)
    }

    @Test fun clipboardQueryIsNeverAnswered() {
        val (t, fx) = term()
        t.feed("\u001b]52;c;?\u0007")
        assertEquals("", fx.sent())
        assertEquals(null, fx.clip)
    }

    @Test fun unterminatedOscDoesNotSwallowEscapes() {
        val (t, _) = term()
        t.feed("\u001b]2;abc\u001b[2Jok")      // ESC [ aborts the OSC and is processed normally
        assertEquals("ok", t.screen()[0])
    }

    @Test fun bracketedPasteWrapsAndSanitizes() {
        val (t, fx) = term()
        t.feed("\u001b[?2004h")
        t.paste("a\nb\u001b[201~c")
        assertEquals("\u001b[200~a\rb[201~c\u001b[201~", fx.sent())
        fx.out.reset()
        t.feed("\u001b[?2004l")
        t.paste("x\ny")
        assertEquals("x\ry", fx.sent())
    }

    @Test fun mouseReportingSgrAndLegacy() {
        val (t, fx) = term()
        t.sendMouse(0, 3, 4, release = false, motion = false)
        assertEquals("", fx.sent())                 // not enabled
        t.feed("\u001b[?1000h\u001b[?1006h")
        t.sendMouse(0, 3, 4, release = false, motion = false)
        t.sendMouse(0, 3, 4, release = true, motion = false)
        assertEquals("\u001b[<0;3;4M\u001b[<0;3;4m", fx.sent())
        fx.out.reset()
        t.feed("\u001b[?1006l")
        t.sendMouse(64, 1, 1, release = false, motion = false)
        assertEquals(byteArrayOf(0x1b, '['.code.toByte(), 'M'.code.toByte(), 96, 33, 33).toList(),
            fx.out.toByteArray().toList())
    }

    @Test fun mouseRightMiddleAndMotionReporting() {
        val (t, fx) = term()
        t.feed("\u001b[?1003h\u001b[?1006h")
        t.sendMouse(1, 5, 6, release = false, motion = false)
        t.sendMouse(2, 7, 8, release = false, motion = false)
        t.sendMouse(0, 9, 10, release = false, motion = true)
        assertEquals("\u001b[<1;5;6M\u001b[<2;7;8M\u001b[<32;9;10M", fx.sent())
    }

    @Test fun focusReporting() {
        val (t, fx) = term()
        t.reportFocus(true)
        assertEquals("", fx.sent())
        t.feed("\u001b[?1004h")
        t.reportFocus(true); t.reportFocus(false)
        assertEquals("\u001b[I\u001b[O", fx.sent())
    }

    @Test fun decLineDrawingCharset() {
        val (t, _) = term()
        t.feed("\u001b(0lqk\u001b(B")
        assertEquals("┌─┐", t.screen()[0])
    }

    @Test fun findTextSearchesVisibleAndHistoryCaseInsensitively() {
        val (t, _) = term(cols = 20, rows = 3)
        t.feed("Needle one\r\nmiddle\r\nNeedle two")
        assertEquals(Pair(0, 0), t.findText("needle", 0, 0, true))
        assertEquals(Pair(2, 0), t.findText("NEEDLE", 1, 0, true))
        assertEquals(Pair(2, 0), t.findText("needle", 2, 10, false))
        assertEquals(Pair(0, 0), t.findText("needle", 2, 0, false))
        assertEquals(null, t.findText("missing", 0, 0, true))
    }

    @Test fun tabsAndBackspace() {
        val (t, _) = term(cols = 20)
        t.feed("a\tb\bX")
        assertEquals("a       X", t.screen()[0])
    }

    @Test fun saveRestoreCursor() {
        val (t, _) = term()
        t.feed("ab\u001b7\u001b[3;5Hzz\u001b8c")
        assertEquals("abc", t.screen()[0])
    }

    @Test fun resizeKeepsContentAndClampsCursor() {
        val (t, _) = term(cols = 10, rows = 4)
        t.feed("one\r\ntwo\r\nthree")
        t.resize(6, 3)
        assertEquals(6, t.cols); assertEquals(3, t.rows)
        assertEquals(listOf("one", "two", "three"), t.screen())
        t.resize(12, 6)
        assertEquals(6, t.rows)
        assertTrue(t.cursorY in 0..5)
        assertEquals("three", t.screen().first { it.startsWith("three") })
    }

    @Test fun shrinkPushesTopLinesToHistoryWhenCursorAtBottom() {
        val (t, _) = term(cols = 10, rows = 4)
        t.feed("1\r\n2\r\n3\r\n4")
        t.resize(10, 2)
        assertEquals(listOf("3", "4"), t.screen())
        assertEquals(2, t.historySize())
    }

    @Test fun synchronizedOutputSuppressesRepaintNotifications() {
        var changed = 0
        val host = object : TerminalEmulator.Host {
            override fun write(data: ByteArray) {}
            override fun onChanged() { changed++ }
        }
        val t = TerminalEmulator(10, 3, 10, host)
        t.feed("\u001b[?2026hhello")
        assertEquals(0, changed)
        t.feed("\u001b[?2026l")
        assertEquals(1, changed)
        assertEquals("hello", t.screen()[0])
    }

    @Test fun repeatPrecedingCharacter() {
        val (t, _) = term()
        t.feed("x\u001b[3b")
        assertEquals("xxxx", t.screen()[0])
    }

    @Test fun eraseUsesCurrentBackground() {
        val (t, _) = term()
        t.feed("\u001b[44m\u001b[2K")
        assertEquals(COLOR_PALETTE or 4, t.lineAt(t.totalLines() - t.rows).bg[5])
    }

    @Test fun clearScrollbackWithEd3() {
        val (t, _) = term(cols = 10, rows = 2)
        t.feed("a\r\nb\r\nc\r\nd")
        assertTrue(t.historySize() > 0)
        t.feed("\u001b[3J")
        assertEquals(0, t.historySize())
    }
}
