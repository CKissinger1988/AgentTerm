package dev.clydevibe.term

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.text.Normalizer

/**
 * A VT100/xterm-compatible terminal emulator: byte stream in, cell grid out.
 *
 * Deliberately free of Android dependencies so it can be unit-tested on the JVM.
 * All public methods that touch the screen are safe to call from any thread; the
 * renderer must hold [lock] while it reads cells.
 *
 * Aimed at modern TUIs (Codex CLI, OpenCode): alternate screen, scroll regions,
 * 256/truecolor SGR, bracketed paste, SGR mouse, focus events, synchronized
 * output, and the device/terminal queries those programs send at startup
 * (cursor position, DA1/DA2, XTVERSION, DECRQM, OSC 4/10/11 colour queries).
 */
class TerminalEmulator(
    cols: Int,
    rows: Int,
    private val maxScrollback: Int,
    private val host: Host,
) {
    interface Host {
        /** Bytes the terminal wants to send back to the application (query replies, etc.). */
        fun write(data: ByteArray)
        fun onTitleChanged(title: String) {}
        fun onBell() {}
        fun onClipboardSet(text: String) {}
        fun onOpenUrl(url: String) {}
        /** Screen content changed. May be called from the reader thread. */
        fun onChanged() {}
    }

    /** One line of cells. Colours use the encoding documented on [COLOR_DEFAULT]. */
    class Row(@JvmField val cols: Int) {
        @JvmField val ch = IntArray(cols)
        @JvmField val fg = IntArray(cols)
        @JvmField val bg = IntArray(cols)
        @JvmField val at = ShortArray(cols)
        @JvmField val extra = arrayOfNulls<String>(cols)
        @JvmField var wrapped = false

        fun clear(from: Int, to: Int, bgc: Int) {
            if (from >= to) return
            if (from > 0 && (at[from].toInt() and ATTR_WIDE_TAIL) != 0) { ch[from - 1] = 0; at[from - 1] = 0 }
            if (to < cols && (at[to].toInt() and ATTR_WIDE_TAIL) != 0) { ch[to] = 0; at[to] = 0 }
            for (i in from until to) { ch[i] = 0; extra[i] = null; fg[i] = 0; bg[i] = bgc; at[i] = 0 }
            if (to >= cols) wrapped = false
        }

        fun isBlank(): Boolean {
            for (i in 0 until cols) if (ch[i] != 0 || extra[i] != null || bg[i] != 0) return false
            return true
        }

        fun resized(n: Int): Row {
            val r = Row(n)
            val m = minOf(n, cols)
            System.arraycopy(ch, 0, r.ch, 0, m)
            System.arraycopy(fg, 0, r.fg, 0, m)
            System.arraycopy(bg, 0, r.bg, 0, m)
            System.arraycopy(at, 0, r.at, 0, m)
            for (i in 0 until m) r.extra[i] = extra[i]
            r.wrapped = wrapped
            if (m > 0 && m < cols && n < cols) {
                // Don't leave half of a wide glyph at the new right edge.
                if ((at[m].toInt() and ATTR_WIDE_TAIL) != 0) { r.ch[m - 1] = 0; r.at[m - 1] = 0 }
                if ((at[m].toInt() and ATTR_WIDE_TAIL) != 0) r.extra[m - 1] = null
            }
            return r
        }

        /** Text of cells [from, to); empty cells become spaces, trailing spaces are kept. */
        fun text(from: Int, to: Int, sb: StringBuilder) {
            for (i in from until minOf(to, cols)) {
                if ((at[i].toInt() and ATTR_WIDE_TAIL) != 0) continue
                val c = ch[i]
                if (c == 0) sb.append(' ') else {
                    sb.appendCodePoint(c)
                    extra[i]?.let(sb::append)
                }
            }
        }
    }

    /** Fixed-capacity ring of rows; index 0 is the oldest line. */
    private class Ring(private val cap: Int) {
        private val a = arrayOfNulls<Row>(cap)
        private var head = 0
        var size = 0
            private set

        operator fun get(i: Int): Row = a[(head + i) % cap]!!
        operator fun set(i: Int, r: Row) { a[(head + i) % cap] = r }

        fun push(r: Row) {
            if (size < cap) {
                a[(head + size) % cap] = r
                size++
            } else {
                a[head] = r
                head = (head + 1) % cap
            }
        }

        fun popLast(): Row {
            val idx = (head + size - 1) % cap
            val r = a[idx]!!
            a[idx] = null
            size--
            return r
        }

        fun dropFirst(n: Int) {
            val k = minOf(n, size).coerceAtLeast(0)
            for (i in 0 until k) a[(head + i) % cap] = null
            head = (head + k) % cap
            size -= k
        }
    }

    private class Saved(
        val x: Int, val y: Int, val fg: Int, val bg: Int, val at: Int,
        val wrapNext: Boolean, val origin: Boolean, val g0: Int, val g1: Int, val gl: Int,
    )

    companion object {
        const val ATTR_BOLD = 1
        const val ATTR_DIM = 2
        const val ATTR_ITALIC = 4
        const val ATTR_UNDERLINE = 8
        const val ATTR_BLINK = 16
        const val ATTR_INVERSE = 32
        const val ATTR_INVISIBLE = 64
        const val ATTR_STRIKE = 128
        const val ATTR_WIDE_TAIL = 256

        /** Colour encoding: 0 = theme default, PALETTE|index (0..255), RGB|0xRRGGBB. */
        const val COLOR_DEFAULT = 0
        const val COLOR_PALETTE = 0x01000000
        const val COLOR_RGB = 0x02000000

        const val MAX_COLS = 1000
        const val MAX_ROWS = 300

        private const val ST_GROUND = 0
        private const val ST_ESC = 1
        private const val ST_ESC_INTER = 2
        private const val ST_CSI = 3
        private const val ST_OSC = 4
        private const val ST_STRING = 5

        private const val MAX_PARAMS = 32
        private const val MAX_OSC = 1 shl 20

        private const val DEC_GRAPHICS = "\u00A0◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }

    @JvmField val lock = Any()

    var cols: Int = cols.coerceIn(2, MAX_COLS); private set
    var rows: Int = rows.coerceIn(1, MAX_ROWS); private set

    // ---- screen buffers --------------------------------------------------------
    private val main = Ring(maxScrollback + MAX_ROWS)
    private var alt: Array<Row> = emptyArray()
    var altScreen = false; private set

    /** Monotonic count of lines pushed into history; renderers use it to keep scroll stable. */
    var totalPushed = 0L; private set

    // ---- cursor and rendition ----------------------------------------------------
    var cursorX = 0; private set
    var cursorY = 0; private set
    private var wrapNext = false
    private var curFg = 0
    private var curBg = 0
    private var curAt = 0
    private var saved: Saved? = null
    private var altSaved: Saved? = null
    private var g0 = 'B'.code
    private var g1 = 'B'.code
    private var gl = 0
    private var lastPrinted = 0

    // ---- modes ---------------------------------------------------------------------
    var appCursorKeys = false; private set
    var appKeypad = false; private set
    var bracketedPaste = false; private set
    /** Kitty keyboard protocol flags enabled by the application. */
    var keyboardProtocol = 0; private set
    private val keyboardProtocolStack = ArrayList<Int>()
    var cursorVisible = true; private set
    var cursorStyle = 0; private set
    var reverseVideo = false; private set
    var mouseMode = 0; private set          // 0 off, 1000 press/release, 1002 drag, 1003 any
    var mouseSgr = false; private set
    var focusReporting = false; private set
    private var autoWrap = true
    private var originMode = false
    private var insertMode = false
    private var lnm = false
    private var syncUpdate = false
    private var syncStartNs = 0L

    private var top = 0
    private var bottom = this.rows - 1
    private var tabs = BooleanArray(this.cols)

    // ---- theme -----------------------------------------------------------------------
    @JvmField val palette: IntArray = Palette.defaults()
    @JvmField var defaultFg: Int = Palette.DEFAULT_FG
    @JvmField var defaultBg: Int = Palette.DEFAULT_BG
    @JvmField var cursorColor: Int = Palette.DEFAULT_CURSOR

    /** Set by the view so CSI 14 t / 16 t can be answered. 0 = unknown. */
    @Volatile var cellWidthPx = 0
    @Volatile var cellHeightPx = 0

    // ---- parser state ------------------------------------------------------------------
    private var state = ST_GROUND
    private val params = IntArray(MAX_PARAMS)
    private val colon = BooleanArray(MAX_PARAMS)
    private var paramCount = 0
    private var cur = 0
    private var curStarted = false
    private var pendingColon = false
    private var csiPrefix = 0
    private var csiInter = 0
    private var escInterTarget = 0
    private val oscBuf = ByteArrayOutputStream()
    private var oscBell = false
    private var stringEscSeen = false
    private var utf8Left = 0
    private var utf8Cp = 0
    private var zwjPending = false
    private var zwjRow: Row? = null
    private var zwjCol = 0

    init {
        for (i in 0 until this.rows) main.push(Row(this.cols))
        alt = Array(this.rows) { Row(this.cols) }
        resetTabs()
    }

    // =====================================================================================
    // Public API
    // =====================================================================================

    fun process(buf: ByteArray, off: Int, len: Int) {
        synchronized(lock) {
            for (i in off until off + len) step(buf[i].toInt() and 0xFF)
        }
        notifyChanged()
    }

    fun resize(newCols: Int, newRows: Int) {
        synchronized(lock) {
            val nc = newCols.coerceIn(2, MAX_COLS)
            val nr = newRows.coerceIn(1, MAX_ROWS)
            if (nc == cols && nr == rows) return
            if (nc != cols) {
                for (i in 0 until main.size) main[i] = main[i].resized(nc)
                alt = Array(alt.size) { alt[it].resized(nc) }
                cols = nc
            }
            if (nr != rows) resizeRows(nr)
            top = 0
            bottom = rows - 1
            cursorX = cursorX.coerceIn(0, cols - 1)
            cursorY = cursorY.coerceIn(0, rows - 1)
            wrapNext = false
            resetTabs()
        }
        notifyChanged()
    }

    /** Number of lines of scrollback plus the screen (or just the screen on the alt buffer). */
    fun totalLines(): Int = if (altScreen) rows else main.size

    /** Lines above the visible screen. */
    fun historySize(): Int = if (altScreen) 0 else main.size - rows

    fun lineAt(abs: Int): Row = if (altScreen) alt[abs] else main[abs]

    /** Extracts text between two absolute positions (inclusive), joining wrapped lines. */
    fun getText(startAbs: Int, startCol: Int, endAbs: Int, endCol: Int): String {
        synchronized(lock) {
            val sb = StringBuilder()
            val total = totalLines()
            val a = startAbs.coerceIn(0, total - 1)
            val b = endAbs.coerceIn(0, total - 1)
            for (y in a..b) {
                val r = lineAt(y)
                val from = if (y == a) startCol.coerceIn(0, cols) else 0
                val to = if (y == b) (endCol + 1).coerceIn(0, cols) else cols
                val line = StringBuilder()
                r.text(from, to, line)
                if (!(y < b && r.wrapped)) {
                    var n = line.length
                    while (n > 0 && line[n - 1] == ' ') n--
                    line.setLength(n)
                }
                sb.append(line)
                if (y < b && !r.wrapped) sb.append('\n')
            }
            return sb.toString()
        }
    }

    /** Finds text in the visible screen and scrollback. The returned column is 0-based. */
    fun findText(query: String, startAbs: Int = 0, startCol: Int = 0, forward: Boolean = true): Pair<Int, Int>? {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return null
        synchronized(lock) {
            val total = totalLines()
            if (total <= 0) return null
            if (forward) {
                var abs = startAbs.coerceIn(0, total - 1)
                var col = startCol.coerceIn(0, cols)
                while (abs < total) {
                    val line = StringBuilder()
                    lineAt(abs).text(0, cols, line)
                    val text = line.toString().lowercase()
                    val found = text.indexOf(needle, col)
                    if (found >= 0) return Pair(abs, found)
                    abs++
                    col = 0
                }
            } else {
                var abs = startAbs.coerceIn(0, total - 1)
                var col = startCol.coerceIn(0, cols)
                while (abs >= 0) {
                    val line = StringBuilder()
                    lineAt(abs).text(0, cols, line)
                    val text = line.toString().lowercase()
                    val from = if (abs == startAbs) {
                        (col - 1).coerceAtLeast(-1).coerceAtMost(text.length)
                    } else text.length
                    val found = text.lastIndexOf(needle, from)
                    if (found >= 0) return Pair(abs, found)
                    abs--
                    col = cols
                }
            }
            return null
        }
    }

    fun paste(text: String) = host.write(pasteBytes(text))

    /** Exact same encoding used by ordinary paste and a transport-confirmed handoff. */
    internal fun pasteBytes(text: String): ByteArray {
        val clean = text.replace("\u001b", "").replace("\r\n", "\n").replace('\n', '\r')
        return (if (bracketedPaste) "\u001b[200~$clean\u001b[201~" else clean).toByteArray(Charsets.UTF_8)
    }

    fun reportFocus(focused: Boolean) {
        if (focusReporting) reply(if (focused) "\u001b[I" else "\u001b[O")
    }

    /**
     * Reports a mouse event if the application enabled mouse tracking.
     * [button]: 0 left, 1 middle, 2 right, 64 wheel up, 65 wheel down. [col]/[row] are 1-based.
     */
    fun sendMouse(button: Int, col: Int, row: Int, release: Boolean, motion: Boolean) {
        if (mouseMode == 0) return
        if (motion && mouseMode == 1000) return
        var cb = button
        if (motion) cb += 32
        if (mouseSgr) {
            reply("\u001b[<$cb;$col;$row" + (if (release) "m" else "M"))
        } else {
            if (col > 223 || row > 223) return
            if (release) cb = 3
            host.write(byteArrayOf(0x1b, '['.code.toByte(), 'M'.code.toByte(),
                (cb + 32).toByte(), (col + 32).toByte(), (row + 32).toByte()))
        }
    }

    // =====================================================================================
    // Parser
    // =====================================================================================

    private fun step(b: Int) {
        when (state) {
            ST_GROUND -> ground(b)
            ST_ESC -> escape(b)
            ST_ESC_INTER -> escInter(b)
            ST_CSI -> csi(b)
            ST_OSC -> osc(b)
            ST_STRING -> string(b)
        }
    }

    private fun ground(b: Int) {
        if (b >= 0x80) {
            if (utf8Left == 0) {
                when (b) {
                    in 0xC2..0xDF -> { utf8Left = 1; utf8Cp = b and 0x1F }
                    in 0xE0..0xEF -> { utf8Left = 2; utf8Cp = b and 0x0F }
                    in 0xF0..0xF4 -> { utf8Left = 3; utf8Cp = b and 0x07 }
                    else -> print(0xFFFD)
                }
            } else if ((b and 0xC0) == 0x80) {
                utf8Cp = (utf8Cp shl 6) or (b and 0x3F)
                if (--utf8Left == 0) print(utf8Cp)
            } else {
                utf8Left = 0
                print(0xFFFD)
                ground(b)
            }
            return
        }
        if (utf8Left != 0) { utf8Left = 0; print(0xFFFD) }
        when {
            b == 0x1B -> state = ST_ESC
            b >= 0x20 && b != 0x7F -> print(b)
            b < 0x20 -> control(b)
        }
    }

    private fun control(b: Int) {
        when (b) {
            0x07 -> host.onBell()
            0x08 -> { if (cursorX > 0) cursorX--; wrapNext = false }
            0x09 -> {
                var x = cursorX
                do { x++ } while (x < cols - 1 && !tabs[x])
                cursorX = minOf(x, cols - 1)
            }
            0x0A, 0x0B, 0x0C -> { index(); if (lnm) cursorX = 0; wrapNext = false }
            0x0D -> { cursorX = 0; wrapNext = false }
            0x0E -> gl = 1
            0x0F -> gl = 0
        }
    }

    private fun escape(b: Int) {
        state = ST_GROUND
        when (b) {
            '['.code -> startCsi()
            ']'.code -> { oscBuf.reset(); state = ST_OSC }
            'P'.code, 'X'.code, '^'.code, '_'.code -> { stringEscSeen = false; state = ST_STRING }
            '7'.code -> saveCursor()
            '8'.code -> restoreCursor()
            'D'.code -> index()
            'E'.code -> { cursorX = 0; index() }
            'M'.code -> reverseIndex()
            'H'.code -> tabs[cursorX] = true
            'c'.code -> fullReset()
            '='.code -> appKeypad = true
            '>'.code -> appKeypad = false
            '('.code, ')'.code, '*'.code, '+'.code, '#'.code -> { escInterTarget = b; state = ST_ESC_INTER }
            0x1B -> state = ST_ESC
            0x18, 0x1A -> {}
            else -> if (b < 0x20) { control(b); state = ST_ESC }
        }
    }

    private fun escInter(b: Int) {
        if (b in 0x20..0x2F) return
        state = ST_GROUND
        when (escInterTarget) {
            '('.code -> g0 = b
            ')'.code -> g1 = b
            '#'.code -> if (b == '8'.code) {
                // DECALN: fill the screen with 'E'
                for (y in 0 until rows) {
                    val r = row(y)
                    for (x in 0 until cols) { r.ch[x] = 'E'.code; r.fg[x] = 0; r.bg[x] = 0; r.at[x] = 0 }
                }
            }
        }
    }

    private fun startCsi() {
        paramCount = 0
        cur = 0
        curStarted = false
        pendingColon = false
        csiPrefix = 0
        csiInter = 0
        state = ST_CSI
    }

    private fun pushParam() {
        if (paramCount < MAX_PARAMS) {
            params[paramCount] = if (curStarted) cur else -1
            colon[paramCount] = pendingColon
            paramCount++
        }
        cur = 0
        curStarted = false
    }

    private fun csi(b: Int) {
        when {
            b in 0x30..0x39 -> { if (cur < 99999) cur = cur * 10 + (b - 0x30); curStarted = true }
            b == ';'.code -> { pushParam(); pendingColon = false }
            b == ':'.code -> { pushParam(); pendingColon = true }
            b in 0x3C..0x3F -> csiPrefix = b
            b in 0x20..0x2F -> csiInter = b
            b in 0x40..0x7E -> {
                if (curStarted || paramCount > 0) pushParam()
                state = ST_GROUND
                dispatchCsi(b)
            }
            b == 0x1B -> state = ST_ESC
            b == 0x18 || b == 0x1A -> state = ST_GROUND
            b < 0x20 -> control(b)
        }
    }

    private fun arg(i: Int, def: Int): Int = if (i < paramCount && params[i] >= 0) params[i] else def
    private fun argN(i: Int): Int { val v = arg(i, 1); return if (v <= 0) 1 else v }

    private fun dispatchCsi(f: Int) {
        when (csiPrefix) {
            0 -> when (csiInter) {
                0 -> csiPlain(f)
                ' '.code -> if (f == 'q'.code) cursorStyle = arg(0, 0)
                '!'.code -> if (f == 'p'.code) softReset()
                '$'.code -> if (f == 'p'.code) {
                    val m = arg(0, 0)
                    val s = when (m) { 4 -> if (insertMode) 1 else 2; 20 -> if (lnm) 1 else 2; else -> 0 }
                    reply("\u001b[$m;$s\$y")
                }
            }
            '?'.code -> when {
                csiInter == 0 && (f == 'h'.code || f == 'l'.code) -> {
                    for (i in 0 until maxOf(paramCount, 1)) setPrivateMode(arg(i, 0), f == 'h'.code)
                }
                csiInter == 0 && f == 'u'.code -> reply("\u001b[?${keyboardProtocol}u")
                csiInter == 0 && f == 'n'.code -> if (arg(0, 0) == 6) {
                    reply("\u001b[?${cursorRowReport()};${cursorX + 1}R")
                }
                csiInter == '$'.code && f == 'p'.code -> {
                    val m = arg(0, 0)
                    reply("\u001b[?$m;${privateModeState(m)}\$y")
                }
                csiInter == 0 && (f == 'J'.code || f == 'K'.code) -> csiPlain(f)
            }
            '>'.code -> when (f) {
                'c'.code -> reply("\u001b[>1;10;0c")
                'q'.code -> reply("\u001bP>|clydevibe(1.0)\u001b\\")
                'u'.code -> {
                    keyboardProtocolStack.add(keyboardProtocol)
                    keyboardProtocol = supportedKeyboardFlags(arg(0, 0))
                }
            }
            '='.code -> if (f == 'u'.code) {
                val flags = supportedKeyboardFlags(arg(0, 0))
                keyboardProtocol = when (arg(1, 1)) {
                    2 -> keyboardProtocol or flags
                    3 -> keyboardProtocol and flags.inv()
                    else -> flags
                }
            }
            '<'.code -> if (f == 'u'.code) {
                val count = arg(0, 1).coerceIn(1, Int.MAX_VALUE)
                repeat(minOf(count, keyboardProtocolStack.size)) {
                    keyboardProtocol = keyboardProtocolStack.removeAt(keyboardProtocolStack.lastIndex)
                }
            }
        }
    }

    // ClydeVibe currently encodes disambiguation and report-all keys. It does
    // not send key-up/repeat events or alternate/associated text codepoints.
    private fun supportedKeyboardFlags(flags: Int): Int = flags and (1 or 8)

    private fun csiPlain(f: Int) {
        when (f) {
            'A'.code -> moveCursor(cursorX, cursorY - argN(0), clampToMargins = true)
            'B'.code, 'e'.code -> moveCursor(cursorX, cursorY + argN(0), clampToMargins = true)
            'C'.code, 'a'.code -> { cursorX = minOf(cursorX + argN(0), cols - 1); wrapNext = false }
            'D'.code -> { cursorX = maxOf(cursorX - argN(0), 0); wrapNext = false }
            'E'.code -> moveCursor(0, cursorY + argN(0), clampToMargins = true)
            'F'.code -> moveCursor(0, cursorY - argN(0), clampToMargins = true)
            'G'.code, '`'.code -> { cursorX = (argN(0) - 1).coerceIn(0, cols - 1); wrapNext = false }
            'H'.code, 'f'.code -> cursorPosition(argN(0) - 1, argN(1) - 1)
            'd'.code -> cursorPosition(argN(0) - 1, cursorX)
            'I'.code -> repeat(argN(0)) { control(0x09) }
            'Z'.code -> repeat(argN(0)) {
                var x = cursorX - 1
                while (x > 0 && !tabs[x]) x--
                cursorX = maxOf(x, 0)
            }
            'J'.code -> eraseInDisplay(arg(0, 0))
            'K'.code -> eraseInLine(arg(0, 0))
            'L'.code -> insertLines(argN(0))
            'M'.code -> deleteLines(argN(0))
            'P'.code -> deleteChars(argN(0))
            '@'.code -> insertChars(argN(0))
            'X'.code -> {
                val n = minOf(argN(0), cols - cursorX)
                row(cursorY).clear(cursorX, cursorX + n, curBg)
            }
            'S'.code -> scrollUpRegion(argN(0), top, bottom)
            'T'.code -> scrollDownRegion(argN(0), top, bottom)
            'm'.code -> sgr()
            'r'.code -> {
                val t = argN(0) - 1
                val b = arg(1, rows).let { if (it <= 0) rows else it } - 1
                if (t < b && b < rows) { top = t; bottom = b } else { top = 0; bottom = rows - 1 }
                cursorPosition(0, 0)
            }
            's'.code -> saveCursor()
            'u'.code -> restoreCursor()
            'h'.code, 'l'.code -> for (i in 0 until maxOf(paramCount, 1)) {
                when (arg(i, 0)) {
                    4 -> insertMode = f == 'h'.code
                    20 -> lnm = f == 'h'.code
                }
            }
            'n'.code -> when (arg(0, 0)) {
                5 -> reply("\u001b[0n")
                6 -> reply("\u001b[${cursorRowReport()};${cursorX + 1}R")
            }
            'c'.code -> if (arg(0, 0) == 0) reply("\u001b[?62;22c")
            'g'.code -> when (arg(0, 0)) {
                0 -> tabs[cursorX] = false
                3 -> tabs.fill(false)
            }
            't'.code -> when (arg(0, 0)) {
                14 -> if (cellWidthPx > 0) reply("\u001b[4;${rows * cellHeightPx};${cols * cellWidthPx}t")
                16 -> if (cellWidthPx > 0) reply("\u001b[6;$cellHeightPx;${cellWidthPx}t")
                18 -> reply("\u001b[8;$rows;${cols}t")
                19 -> reply("\u001b[9;$rows;${cols}t")
            }
            'b'.code -> if (lastPrinted != 0) repeat(minOf(argN(0), 65535)) { print(lastPrinted) }
        }
    }

    private fun cursorRowReport(): Int = if (originMode) cursorY - top + 1 else cursorY + 1

    // ---- SGR ----------------------------------------------------------------------------

    private fun sgr() {
        if (paramCount == 0) { resetAttrs(); return }
        var i = 0
        while (i < paramCount) {
            val p = arg(i, 0)
            when (p) {
                0 -> resetAttrs()
                1 -> curAt = curAt or ATTR_BOLD
                2 -> curAt = curAt or ATTR_DIM
                3 -> curAt = curAt or ATTR_ITALIC
                4 -> {
                    // 4:0 clears underline, any other style sets it.
                    val sub = if (i + 1 < paramCount && colon[i + 1]) arg(i + 1, 1) else 1
                    if (i + 1 < paramCount && colon[i + 1]) i++
                    curAt = if (sub == 0) curAt and ATTR_UNDERLINE.inv() else curAt or ATTR_UNDERLINE
                }
                5, 6 -> curAt = curAt or ATTR_BLINK
                7 -> curAt = curAt or ATTR_INVERSE
                8 -> curAt = curAt or ATTR_INVISIBLE
                9 -> curAt = curAt or ATTR_STRIKE
                21 -> curAt = curAt or ATTR_UNDERLINE
                22 -> curAt = curAt and (ATTR_BOLD or ATTR_DIM).inv()
                23 -> curAt = curAt and ATTR_ITALIC.inv()
                24 -> curAt = curAt and ATTR_UNDERLINE.inv()
                25 -> curAt = curAt and ATTR_BLINK.inv()
                27 -> curAt = curAt and ATTR_INVERSE.inv()
                28 -> curAt = curAt and ATTR_INVISIBLE.inv()
                29 -> curAt = curAt and ATTR_STRIKE.inv()
                in 30..37 -> curFg = COLOR_PALETTE or (p - 30)
                39 -> curFg = 0
                in 40..47 -> curBg = COLOR_PALETTE or (p - 40)
                49 -> curBg = 0
                in 90..97 -> curFg = COLOR_PALETTE or (p - 90 + 8)
                in 100..107 -> curBg = COLOR_PALETTE or (p - 100 + 8)
                38, 48, 58 -> {
                    val (color, consumed) = extendedColor(i)
                    if (color != null) {
                        if (p == 38) curFg = color else if (p == 48) curBg = color
                    }
                    i += consumed
                }
            }
            i++
        }
    }

    /** Parses the arguments after 38/48/58 at index [i]. Returns (colour or null, params consumed). */
    private fun extendedColor(i: Int): Pair<Int?, Int> {
        if (i + 1 >= paramCount) return Pair(null, 0)
        val colonForm = colon[i + 1]
        val mode = arg(i + 1, -1)
        if (mode == 5) {
            if (i + 2 >= paramCount) return Pair(null, 1)
            val idx = arg(i + 2, 0).coerceIn(0, 255)
            return Pair(COLOR_PALETTE or idx, 2)
        }
        if (mode == 2) {
            // ; form: 2;r;g;b   : form: 2:[colourspace:]r:g:b
            var start = i + 2
            var consumed = 4
            if (colonForm) {
                var n = 0
                var j = i + 2
                while (j < paramCount && colon[j]) { n++; j++ }
                if (n >= 4) { start++; consumed = 5 }
                consumed = minOf(consumed, paramCount - 1 - i)
            }
            if (start + 2 > paramCount - 1) return Pair(null, paramCount - 1 - i)
            val r = arg(start, 0).coerceIn(0, 255)
            val g = arg(start + 1, 0).coerceIn(0, 255)
            val b = arg(start + 2, 0).coerceIn(0, 255)
            return Pair(COLOR_RGB or (r shl 16) or (g shl 8) or b, consumed)
        }
        return Pair(null, 0)
    }

    private fun resetAttrs() { curFg = 0; curBg = 0; curAt = 0 }

    // ---- modes ---------------------------------------------------------------------------

    private fun setPrivateMode(mode: Int, on: Boolean) {
        when (mode) {
            1 -> appCursorKeys = on
            5 -> reverseVideo = on
            6 -> { originMode = on; cursorPosition(0, 0) }
            7 -> autoWrap = on
            25 -> cursorVisible = on
            47, 1047 -> if (on) enterAlt(false) else exitAlt(false)
            1049 -> if (on) enterAlt(true) else exitAlt(true)
            1000, 1002, 1003 -> mouseMode = if (on) mode else if (mouseMode == mode) 0 else mouseMode
            1004 -> focusReporting = on
            1006 -> mouseSgr = on
            2004 -> bracketedPaste = on
            2026 -> {
                syncUpdate = on
                if (on) syncStartNs = System.nanoTime()
            }
        }
    }

    private fun privateModeState(mode: Int): Int {
        val v: Boolean? = when (mode) {
            1 -> appCursorKeys
            5 -> reverseVideo
            6 -> originMode
            7 -> autoWrap
            25 -> cursorVisible
            47, 1047, 1049 -> altScreen
            1000, 1002, 1003 -> mouseMode == mode
            1004 -> focusReporting
            1006 -> mouseSgr
            2004 -> bracketedPaste
            2026 -> syncUpdate
            else -> null
        }
        return if (v == null) 0 else if (v) 1 else 2
    }

    private fun softReset() {
        resetAttrs()
        insertMode = false; originMode = false; autoWrap = true; lnm = false
        appCursorKeys = false; appKeypad = false; cursorVisible = true
        top = 0; bottom = rows - 1
        g0 = 'B'.code; g1 = 'B'.code; gl = 0
        saved = null
    }

    fun reset() {
        synchronized(lock) { fullReset() }
        host.onChanged()
    }

    fun clearScrollback() {
        synchronized(lock) {
            if (!altScreen) main.dropFirst((main.size - rows).coerceAtLeast(0))
        }
        host.onChanged()
    }

    fun clearScreen() {
        synchronized(lock) {
            for (y in 0 until rows) row(y).clear(0, cols, curBg)
            cursorX = 0; cursorY = 0; wrapNext = false
        }
        host.onChanged()
    }

    private fun fullReset() {
        softReset()
        keyboardProtocol = 0
        keyboardProtocolStack.clear()
        mouseMode = 0; mouseSgr = false; focusReporting = false; bracketedPaste = false
        reverseVideo = false; syncUpdate = false; cursorStyle = 0
        if (altScreen) exitAlt(false)
        cursorX = 0; cursorY = 0; wrapNext = false
        for (y in 0 until rows) row(y).clear(0, cols, 0)
        resetTabs()
        System.arraycopy(Palette.defaults(), 0, palette, 0, 256)
        defaultFg = Palette.DEFAULT_FG; defaultBg = Palette.DEFAULT_BG; cursorColor = Palette.DEFAULT_CURSOR
    }

    private fun enterAlt(save: Boolean) {
        if (altScreen) return
        if (save) altSaved = snapshot()
        altScreen = true
        alt = Array(rows) { Row(cols) }
        wrapNext = false
    }

    private fun exitAlt(restore: Boolean) {
        if (!altScreen) return
        altScreen = false
        if (restore) altSaved?.let { applySaved(it) }
        wrapNext = false
    }

    // ---- OSC / strings ---------------------------------------------------------------------

    private fun osc(b: Int) {
        when {
            b == 0x07 -> { oscBell = true; finishOsc() }
            b == 0x9C -> { oscBell = false; finishOsc() }
            b == 0x1B -> { stringEscSeen = true; state = ST_STRING; oscPending = true }
            b == 0x18 || b == 0x1A -> state = ST_GROUND
            else -> if (oscBuf.size() < MAX_OSC) oscBuf.write(b)
        }
    }

    private var oscPending = false

    private fun string(b: Int) {
        // Shared handler for DCS/APC/PM/SOS (ignored) and the ESC seen inside an OSC.
        if (stringEscSeen) {
            stringEscSeen = false
            if (b == '\\'.code) {
                state = ST_GROUND
                if (oscPending) { oscPending = false; oscBell = false; finishOsc() }
                return
            }
            if (oscPending) {
                // ESC not followed by '\': abort the OSC and treat as a new escape.
                oscPending = false
                state = ST_ESC
                escape(b)
                return
            }
        }
        when (b) {
            0x1B -> stringEscSeen = true
            0x9C, 0x07 -> state = ST_GROUND
            0x18, 0x1A -> state = ST_GROUND
        }
    }

    private fun finishOsc() {
        state = ST_GROUND
        val s = String(oscBuf.toByteArray(), Charsets.UTF_8)
        oscBuf.reset()
        val semi = s.indexOf(';')
        val code = (if (semi < 0) s else s.substring(0, semi)).toIntOrNull() ?: return
        val rest = if (semi < 0) "" else s.substring(semi + 1)
        when (code) {
            0, 2 -> host.onTitleChanged(rest)
            4 -> oscPalette(rest)
            10 -> oscDynamicColor(10, rest)
            11 -> oscDynamicColor(11, rest)
            12 -> oscDynamicColor(12, rest)
            52 -> {
                val semi2 = rest.indexOf(';')
                if (semi2 >= 0) {
                    val data = rest.substring(semi2 + 1)
                    if (data != "?" && data.isNotEmpty()) {
                        try {
                            host.onClipboardSet(String(Base64.getMimeDecoder().decode(data), Charsets.UTF_8))
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                }
            }
            104 -> {
                val d = Palette.defaults()
                if (rest.isEmpty()) System.arraycopy(d, 0, palette, 0, 256)
                else rest.split(';').mapNotNull { it.toIntOrNull() }.filter { it in 0..255 }.forEach { palette[it] = d[it] }
            }
            110 -> defaultFg = Palette.DEFAULT_FG
            111 -> defaultBg = Palette.DEFAULT_BG
            112 -> cursorColor = Palette.DEFAULT_CURSOR
            9999 -> {
                // Private: "9999;open;<url>" - emitted by the bundled xdg-open shim.
                if (rest.startsWith("open;")) host.onOpenUrl(rest.substring(5))
            }
        }
    }

    private fun oscTerminator(): String = if (oscBell) "\u0007" else "\u001b\\"

    private fun oscPalette(rest: String) {
        val parts = rest.split(';')
        var i = 0
        while (i + 1 < parts.size) {
            val idx = parts[i].toIntOrNull()
            val spec = parts[i + 1]
            if (idx != null && idx in 0..255) {
                if (spec == "?") reply("\u001b]4;$idx;${formatColor(palette[idx])}${oscTerminator()}")
                else parseColor(spec)?.let { palette[idx] = it }
            }
            i += 2
        }
    }

    private fun oscDynamicColor(code: Int, rest: String) {
        val spec = rest.substringBefore(';')
        if (spec == "?") {
            val c = when (code) { 10 -> defaultFg; 11 -> defaultBg; else -> cursorColor }
            reply("\u001b]$code;${formatColor(c)}${oscTerminator()}")
        } else {
            parseColor(spec)?.let {
                when (code) { 10 -> defaultFg = it; 11 -> defaultBg = it; else -> cursorColor = it }
            }
        }
    }

    private fun formatColor(c: Int): String {
        fun h(v: Int) = String.format("%04x", v * 257)
        return "rgb:${h((c shr 16) and 0xFF)}/${h((c shr 8) and 0xFF)}/${h(c and 0xFF)}"
    }

    private fun parseColor(s: String): Int? {
        try {
            if (s.startsWith("#")) {
                val h = s.substring(1)
                return when (h.length) {
                    3 -> argb(h[0].digitToInt(16) * 17, h[1].digitToInt(16) * 17, h[2].digitToInt(16) * 17)
                    6 -> argb(h.substring(0, 2).toInt(16), h.substring(2, 4).toInt(16), h.substring(4, 6).toInt(16))
                    else -> null
                }
            }
            if (s.startsWith("rgb:")) {
                val c = s.substring(4).split('/')
                if (c.size != 3) return null
                fun comp(x: String): Int {
                    val v = x.toInt(16)
                    return when (x.length) { 1 -> v * 17; 2 -> v; 3 -> v shr 4; 4 -> v shr 8; else -> throw NumberFormatException() }
                }
                return argb(comp(c[0]), comp(c[1]), comp(c[2]))
            }
        } catch (_: NumberFormatException) {
        }
        return null
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    // =====================================================================================
    // Screen operations
    // =====================================================================================

    private fun row(y: Int): Row = if (altScreen) alt[y] else main[main.size - rows + y]

    private fun setRow(y: Int, r: Row) {
        if (altScreen) alt[y] = r else main[main.size - rows + y] = r
    }

    private fun blankRow(): Row {
        val r = Row(cols)
        if (curBg != 0) java.util.Arrays.fill(r.bg, curBg)
        return r
    }

    private fun print(cpIn: Int) {
        var cp = cpIn
        if (cp < 0x80) {
            val set = if (gl == 0) g0 else g1
            if (set == '0'.code && cp in 0x5F..0x7E) cp = DEC_GRAPHICS[cp - 0x5F].code
        }
        if (cp == 0x200D) {
            val target = previousCell()
            if (target != null) {
                target.first.extra[target.second] = (target.first.extra[target.second] ?: "") + "\u200d"
                zwjPending = true
                zwjRow = target.first
                zwjCol = target.second
            }
            return
        }
        if (zwjPending) {
            val r = zwjRow
            if (r != null) r.extra[zwjCol] = (r.extra[zwjCol] ?: "") + String(Character.toChars(cp))
            if (!isCombiningMark(cp) && cp != 0xFE0F) zwjPending = false
            return
        }
        if (isCombiningMark(cp)) {
            appendCombiningMark(cp)
            return
        }
        val w = CharWidth.of(cp)
        if (w == 0) return
        lastPrinted = cp

        if (wrapNext) {
            wrapNext = false
            if (autoWrap) { row(cursorY).wrapped = true; cursorX = 0; index() }
        }
        if (w == 2 && cursorX >= cols - 1) {
            if (!autoWrap) return
            row(cursorY).clear(cursorX, cols, curBg)
            row(cursorY).wrapped = true
            cursorX = 0
            index()
        }
        if (insertMode) insertChars(w)

        val r = row(cursorY)
        val x = cursorX
        // Overwriting half of an existing wide glyph blanks the other half.
        if ((r.at[x].toInt() and ATTR_WIDE_TAIL) != 0 && x > 0) { r.ch[x - 1] = 0; r.at[x - 1] = 0 }
        if (x + w < cols && (r.at[x + w].toInt() and ATTR_WIDE_TAIL) != 0) { r.ch[x + w] = 0; r.at[x + w] = 0 }

        r.ch[x] = cp; r.fg[x] = curFg; r.bg[x] = curBg; r.at[x] = curAt.toShort()
        if (w == 2) {
            r.ch[x + 1] = 0; r.fg[x + 1] = curFg; r.bg[x + 1] = curBg
            r.at[x + 1] = (curAt or ATTR_WIDE_TAIL).toShort()
        }
        val nx = x + w
        if (nx >= cols) {
            cursorX = cols - 1
            if (autoWrap) wrapNext = true
        } else {
            cursorX = nx
        }
    }

    private fun isCombiningMark(cp: Int): Boolean {
        if (cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF) return true
        return when (Character.getType(cp)) {
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            Character.NON_SPACING_MARK.toInt() -> true
            else -> false
        }
    }

    private fun previousCell(): Pair<Row, Int>? {
        val r = row(cursorY)
        var x = if (wrapNext) cursorX else cursorX - 1
        if (x < 0) return null
        if ((r.at[x].toInt() and ATTR_WIDE_TAIL) != 0 && x > 0) x--
        if (r.ch[x] == 0) return null
        return Pair(r, x)
    }

    private fun appendCombiningMark(cp: Int) {
        val target = previousCell() ?: return
        val r = target.first
        val x = target.second
        val base = String(Character.toChars(r.ch[x]))
        val mark = String(Character.toChars(cp))
        val composed = Normalizer.normalize(base + mark, Normalizer.Form.NFC)
        if (composed.codePointCount(0, composed.length) == 1) {
            r.ch[x] = composed.codePointAt(0)
        } else {
            r.extra[x] = (r.extra[x] ?: "") + mark
        }
    }

    private fun index() {
        if (cursorY == bottom) scrollUpRegion(1, top, bottom)
        else if (cursorY < rows - 1) cursorY++
    }

    private fun reverseIndex() {
        if (cursorY == top) scrollDownRegion(1, top, bottom)
        else if (cursorY > 0) cursorY--
    }

    private fun scrollUpRegion(n0: Int, t: Int, b: Int) {
        val n = minOf(n0, b - t + 1)
        if (n <= 0) return
        if (!altScreen && t == 0 && b == rows - 1) {
            repeat(n) { main.push(blankRow()); totalPushed++ }
        } else {
            for (y in t..b - n) setRow(y, row(y + n))
            for (y in b - n + 1..b) setRow(y, blankRow())
        }
    }

    private fun scrollDownRegion(n0: Int, t: Int, b: Int) {
        val n = minOf(n0, b - t + 1)
        if (n <= 0) return
        for (y in b downTo t + n) setRow(y, row(y - n))
        for (y in t until t + n) setRow(y, blankRow())
    }

    private fun insertLines(n: Int) {
        if (cursorY < top || cursorY > bottom) return
        scrollDownRegion(n, cursorY, bottom)
        cursorX = 0
        wrapNext = false
    }

    private fun deleteLines(n: Int) {
        if (cursorY < top || cursorY > bottom) return
        scrollUpRegion(n, cursorY, bottom)
        cursorX = 0
        wrapNext = false
    }

    private fun insertChars(n0: Int) {
        val r = row(cursorY)
        val n = minOf(n0, cols - cursorX)
        val len = cols - cursorX - n
        if (len > 0) {
            System.arraycopy(r.ch, cursorX, r.ch, cursorX + n, len)
            System.arraycopy(r.fg, cursorX, r.fg, cursorX + n, len)
            System.arraycopy(r.bg, cursorX, r.bg, cursorX + n, len)
            System.arraycopy(r.at, cursorX, r.at, cursorX + n, len)
        }
        r.clear(cursorX, cursorX + n, curBg)
        wrapNext = false
    }

    private fun deleteChars(n0: Int) {
        val r = row(cursorY)
        val n = minOf(n0, cols - cursorX)
        val len = cols - cursorX - n
        if (len > 0) {
            System.arraycopy(r.ch, cursorX + n, r.ch, cursorX, len)
            System.arraycopy(r.fg, cursorX + n, r.fg, cursorX, len)
            System.arraycopy(r.bg, cursorX + n, r.bg, cursorX, len)
            System.arraycopy(r.at, cursorX + n, r.at, cursorX, len)
        }
        r.clear(cols - n, cols, curBg)
        wrapNext = false
    }

    private fun eraseInLine(mode: Int) {
        val r = row(cursorY)
        when (mode) {
            0 -> r.clear(cursorX, cols, curBg)
            1 -> r.clear(0, cursorX + 1, curBg)
            2 -> r.clear(0, cols, curBg)
        }
    }

    private fun eraseInDisplay(mode: Int) {
        when (mode) {
            0 -> { eraseInLine(0); for (y in cursorY + 1 until rows) row(y).clear(0, cols, curBg) }
            1 -> { for (y in 0 until cursorY) row(y).clear(0, cols, curBg); eraseInLine(1) }
            2 -> for (y in 0 until rows) row(y).clear(0, cols, curBg)
            3 -> if (!altScreen) main.dropFirst(main.size - rows)
        }
    }

    private fun cursorPosition(y: Int, x: Int) {
        cursorX = x.coerceIn(0, cols - 1)
        cursorY = if (originMode) (top + y).coerceIn(top, bottom) else y.coerceIn(0, rows - 1)
        wrapNext = false
    }

    private fun moveCursor(x: Int, y: Int, clampToMargins: Boolean) {
        cursorX = x.coerceIn(0, cols - 1)
        // Moves stop at the scroll margin only if the cursor started inside the region.
        val inRegion = cursorY in top..bottom
        cursorY = if (clampToMargins && inRegion) y.coerceIn(top, bottom) else y.coerceIn(0, rows - 1)
        wrapNext = false
    }

    private fun snapshot() = Saved(cursorX, cursorY, curFg, curBg, curAt, wrapNext, originMode, g0, g1, gl)

    private fun saveCursor() { saved = snapshot() }

    private fun applySaved(s: Saved) {
        cursorX = s.x.coerceIn(0, cols - 1); cursorY = s.y.coerceIn(0, rows - 1)
        curFg = s.fg; curBg = s.bg; curAt = s.at
        wrapNext = s.wrapNext; originMode = s.origin
        g0 = s.g0; g1 = s.g1; gl = s.gl
    }

    private fun restoreCursor() {
        val s = saved
        if (s != null) applySaved(s) else { cursorX = 0; cursorY = 0; wrapNext = false; resetAttrs(); originMode = false }
    }

    private fun resetTabs() {
        tabs = BooleanArray(cols)
        var i = 8
        while (i < cols) { tabs[i] = true; i += 8 }
    }

    private fun resizeRows(nr: Int) {
        val old = rows
        if (nr > old) {
            var add = nr - old
            if (!altScreen) {
                val pull = minOf(add, main.size - old)
                cursorY += pull
                add -= pull
            }
            repeat(add) { main.push(Row(cols)) }
            alt = Array(nr) { if (it < alt.size) alt[it] else Row(cols) }
        } else {
            var r = old
            while (r > nr) {
                if (altScreen) main.popLast()
                else if (cursorY < r - 1 && main[main.size - 1].isBlank()) main.popLast()
                else cursorY--
                r--
            }
            alt = Array(nr) { alt[it] }
        }
        rows = nr
    }

    private fun reply(s: String) = host.write(s.toByteArray(Charsets.UTF_8))

    private fun notifyChanged() {
        if (syncUpdate) {
            if (System.nanoTime() - syncStartNs < 150_000_000L) return
            syncUpdate = false
        }
        host.onChanged()
    }
}
