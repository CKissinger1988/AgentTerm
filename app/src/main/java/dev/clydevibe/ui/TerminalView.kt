package dev.clydevibe.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputType
import android.view.ActionMode
import android.view.GestureDetector
import android.view.Gravity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import dev.clydevibe.term.TerminalEmulator
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_BOLD
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_DIM
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_INVERSE
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_INVISIBLE
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_ITALIC
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_STRIKE
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_UNDERLINE
import dev.clydevibe.term.TerminalEmulator.Companion.ATTR_WIDE_TAIL
import dev.clydevibe.term.TerminalSession
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Renders a [TerminalSession] and turns touch, keyboard and IME input into terminal input.
 *
 * Gestures: drag = scroll history (or mouse wheel / arrow keys for full-screen apps),
 * tap = show keyboard / open URL / mouse click, long-press = select text, pinch = font size.
 */
class TerminalView(context: Context) : View(context) {

    interface Callbacks {
        fun onUrlTapped(url: String)
        fun onModifiersChanged()
        fun onFontSizeChanged(sp: Float)
        fun contextActions(view: TerminalView): Set<TerminalContextMenu.Action> = emptySet()
        fun onCaptureTask(text: String) = Unit
        fun onContextAction(action: TerminalContextMenu.Action, link: String?, view: TerminalView) = Unit
    }

    var callbacks: Callbacks? = null

    var session: TerminalSession? = null
        set(value) {
            cancelSecondaryGesture()
            mouseContextPopup?.dismiss()
            if (field !== value) {
                searchQuery = ""
                searchAbs = -1
                searchCol = 0
            }
            field = value
            scrollOffset = 0
            scrollAccum = 0f
            lastPushed = value?.emulator?.totalPushed ?: 0L
            lastAlt = value?.emulator?.altScreen ?: false
            clearSelection()
            applySize()
            invalidate()
        }

    var fontSizeSp: Float = 14f
        set(v) {
            field = v.coerceIn(7f, 40f)
            applyFont()
            applySize()
            invalidate()
        }

    /** Sticky modifier state for the extra-keys row: 0 off, 1 next key only, 2 locked. */
    var ctrlState = 0
    var altState = 0

    /** Size of the visible grid; 80x24 until the view has been laid out. */
    var gridCols = 80; private set
    var gridRows = 24; private set

    // ---- metrics -----------------------------------------------------------------------------
    private val density = resources.displayMetrics.density
    private val padH = (4 * density).roundToInt()
    private val padV = (2 * density).roundToInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint()
    private var tfRegular: Typeface = Typeface.MONOSPACE
    private var tfBold: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private var tfItalic: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.ITALIC)
    private var tfBoldItalic: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD_ITALIC)
    private var cellW = 8f
    private var cellH = 16
    private var baseline = 12f

    // ---- scrolling / selection state ------------------------------------------------------------
    private var scrollOffset = 0
    private var scrollAccum = 0f
    private var lastPushed = 0L
    private var lastAlt = false
    private var flingV = 0f

    private var selecting = false
    private var hasSelection = false
    private var selAnchorAbs = 0
    private var selAnchorCol = 0
    private var selEndAbs = 0
    private var selEndCol = 0
    private var actionMode: ActionMode? = null
    private var suppressSelectionClear = false

    private var composing = ""
    private var hitAbs = 0
    private var hitCol = 0
    private var hitRow = 0

    private var cellFg = IntArray(0)
    private var cellBg = IntArray(0)
    private var runBuf = CharArray(0)

    private val selBg = 0xFF264F78.toInt()
    private val selFg = 0xFFFFFFFF.toInt()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        applyFont()
    }

    // =========================================================================================
    // Font & layout
    // =========================================================================================

    private fun applyFont() {
        paint.typeface = tfRegular
        paint.textSize = fontSizeSp * resources.displayMetrics.scaledDensity
        val fm = paint.fontMetrics
        cellW = max(1f, paint.measureText("MMMMMMMMMM") / 10f)
        cellH = max(1, ceil(fm.descent - fm.ascent).toInt())
        baseline = -fm.ascent
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applySize()
    }

    private fun applySize() {
        if (width <= 0 || height <= 0) return
        val cols = ((width - 2 * padH) / cellW).toInt().coerceAtLeast(2)
        val rows = ((height - 2 * padV) / cellH).coerceAtLeast(1)
        gridCols = cols
        gridRows = rows
        session?.let { s ->
            s.emulator.cellWidthPx = cellW.toInt()
            s.emulator.cellHeightPx = cellH
            if (s.emulator.cols != cols || s.emulator.rows != rows) s.resize(cols, rows, width, height)
        }
        if (scrollOffset > 0) scrollOffset = min(scrollOffset, session?.emulator?.historySize() ?: 0)
    }

    /** Call (on the main thread) when the session reports new output. */
    fun onSessionChanged() {
        val emu = session?.emulator ?: return
        val pushed = emu.totalPushed
        val delta = (pushed - lastPushed).toInt()
        lastPushed = pushed
        if (delta > 0) {
            if (scrollOffset > 0) scrollOffset = min(scrollOffset + delta, emu.historySize())
            if (hasSelection && !selecting) clearSelection()
        }
        if (emu.altScreen != lastAlt) {
            lastAlt = emu.altScreen
            scrollOffset = 0
            clearSelection()
        }
        if (scrollOffset > emu.historySize()) scrollOffset = emu.historySize()
        postInvalidateOnAnimation()
    }

    // =========================================================================================
    // Drawing
    // =========================================================================================

    override fun onDraw(canvas: Canvas) {
        val emu = session?.emulator
        if (emu == null) {
            canvas.drawColor(0xFF0E1116.toInt())
            return
        }
        synchronized(emu.lock) { drawTerminal(canvas, emu) }
    }

    private fun resolve(c: Int, def: Int, pal: IntArray): Int = when (c ushr 24) {
        0 -> def
        1 -> pal[c and 0xFF]
        else -> 0xFF000000.toInt() or (c and 0xFFFFFF)
    }

    private fun blend(a: Int, b: Int): Int {
        val r = (((a shr 16) and 0xFF) + ((b shr 16) and 0xFF)) / 2
        val g = (((a shr 8) and 0xFF) + ((b shr 8) and 0xFF)) / 2
        val bl = ((a and 0xFF) + (b and 0xFF)) / 2
        return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or bl
    }

    private fun typefaceFor(at: Int): Typeface = when {
        at and ATTR_BOLD != 0 && at and ATTR_ITALIC != 0 -> tfBoldItalic
        at and ATTR_BOLD != 0 -> tfBold
        at and ATTR_ITALIC != 0 -> tfItalic
        else -> tfRegular
    }

    private fun px(col: Int): Float = padH + (col * cellW).roundToInt().toFloat()

    private fun drawTerminal(canvas: Canvas, emu: TerminalEmulator) {
        val rows = emu.rows
        val cols = emu.cols
        val total = emu.totalLines()
        val maxOff = emu.historySize()
        if (scrollOffset > maxOff) scrollOffset = maxOff
        val firstAbs = total - rows - scrollOffset
        val pal = emu.palette
        var defFg = emu.defaultFg
        var defBg = emu.defaultBg
        if (emu.reverseVideo) { val t = defFg; defFg = defBg; defBg = t }
        canvas.drawColor(defBg)

        if (cellFg.size < cols) { cellFg = IntArray(cols); cellBg = IntArray(cols); runBuf = CharArray(cols) }
        val sel = selectionBounds()
        val showCursor = scrollOffset == 0 && emu.cursorVisible
        val curStyle = emu.cursorStyle
        val blockCursor = curStyle <= 2

        for (y in 0 until rows) {
            val abs = firstAbs + y
            if (abs < 0 || abs >= total) continue
            val row = emu.lineAt(abs)
            val top = padV + y * cellH
            val bottom = top + cellH
            val rowCols = min(cols, row.cols)

            var selFrom = 1
            var selTo = 0
            if (sel != null && abs >= sel[0] && abs <= sel[2]) {
                selFrom = if (abs == sel[0]) sel[1] else 0
                selTo = if (abs == sel[2]) sel[3] else cols - 1
            }

            // 1. resolve per-cell colours
            for (x in 0 until rowCols) {
                val at = row.at[x].toInt()
                var fg = resolve(row.fg[x], defFg, pal)
                var bg = resolve(row.bg[x], defBg, pal)
                if (at and ATTR_INVERSE != 0) { val t = fg; fg = bg; bg = t }
                if (at and ATTR_DIM != 0) fg = blend(fg, bg)
                if (at and ATTR_INVISIBLE != 0) fg = bg
                if (x in selFrom..selTo) { bg = selBg; fg = selFg }
                if (showCursor && blockCursor && y == emu.cursorY && x == emu.cursorX) { bg = emu.cursorColor; fg = defBg }
                cellFg[x] = fg
                cellBg[x] = bg
            }

            // 2. backgrounds, merged into runs
            var x = 0
            while (x < rowCols) {
                val bg = cellBg[x]
                var e = x + 1
                while (e < rowCols && cellBg[e] == bg) e++
                if (bg != defBg) {
                    bgPaint.color = bg
                    canvas.drawRect(px(x), top.toFloat(), px(e), bottom.toFloat(), bgPaint)
                }
                x = e
            }

            // 3. text
            val baseY = top + baseline
            x = 0
            while (x < rowCols) {
                val cp = row.ch[x]
                val at = row.at[x].toInt()
                if ((at and ATTR_WIDE_TAIL) != 0 || cp == 0 || cp == 32) { x++; continue }
                if (cp in 0x21..0x7E) {
                    val fg = cellFg[x]
                    val style = at and (ATTR_BOLD or ATTR_ITALIC)
                    var n = 0
                    var e = x
                    while (e < rowCols) {
                        val c2 = row.ch[e]
                        val a2 = row.at[e].toInt()
                        if (c2 !in 0x21..0x7E || cellFg[e] != fg || (a2 and (ATTR_BOLD or ATTR_ITALIC)) != style) break
                        runBuf[n++] = c2.toChar()
                        e++
                    }
                    paint.color = fg
                    paint.typeface = typefaceFor(style)
                    canvas.drawText(runBuf, 0, n, px(x), baseY, paint)
                    x = e
                } else {
                    val wide = x + 1 < rowCols && (row.at[x + 1].toInt() and ATTR_WIDE_TAIL) != 0
                    drawGlyph(canvas, cp, x, if (wide) 2 else 1, top, bottom, baseY, cellFg[x], at)
                    x += if (wide) 2 else 1
                }
            }

            // 4. underline / strikethrough
            val lineH = max(1f, density)
            for (cx in 0 until rowCols) {
                val at = row.at[cx].toInt()
                if (at and (ATTR_UNDERLINE or ATTR_STRIKE) == 0) continue
                bgPaint.color = cellFg[cx]
                if (at and ATTR_UNDERLINE != 0) {
                    canvas.drawRect(px(cx), bottom - lineH - density, px(cx + 1), bottom - density, bgPaint)
                }
                if (at and ATTR_STRIKE != 0) {
                    val my = top + cellH / 2f
                    canvas.drawRect(px(cx), my, px(cx + 1), my + lineH, bgPaint)
                }
            }

            // 5. non-block cursors
            if (showCursor && !blockCursor && y == emu.cursorY) {
                bgPaint.color = emu.cursorColor
                val l = px(emu.cursorX)
                if (curStyle <= 4) canvas.drawRect(l, bottom - 2 * density, px(emu.cursorX + 1), bottom.toFloat(), bgPaint)
                else canvas.drawRect(l, top.toFloat(), l + 2 * density, bottom.toFloat(), bgPaint)
            }
        }
    }

    private fun drawGlyph(canvas: Canvas, cp: Int, col: Int, cells: Int, top: Int, bottom: Int, baseY: Float, fg: Int, at: Int) {
        val left = px(col).toInt()
        val right = px(col + cells).toInt()
        if (GlyphRenderer.draw(canvas, cp, left, top, right, bottom, fg)) return
        val s = String(Character.toChars(cp))
        paint.color = fg
        paint.typeface = typefaceFor(at and (ATTR_BOLD or ATTR_ITALIC))
        val gw = paint.measureText(s)
        val cw = (right - left).toFloat()
        if (gw > cw * 1.05f) {
            canvas.save()
            canvas.scale(cw / gw, 1f, left.toFloat(), baseY)
            canvas.drawText(s, left.toFloat(), baseY, paint)
            canvas.restore()
        } else {
            canvas.drawText(s, left + (cw - gw) / 2f, baseY, paint)
        }
    }

    // =========================================================================================
    // Coordinates, selection
    // =========================================================================================

    /** Maps a touch point to absolute line/column, stored in hitAbs/hitCol/hitRow. */
    private fun locate(x: Float, y: Float) {
        val emu = session?.emulator ?: return
        val cols = emu.cols
        val rows = emu.rows
        hitCol = ((x - padH) / cellW).toInt().coerceIn(0, cols - 1)
        hitRow = ((y - padV) / cellH).toInt().coerceIn(0, rows - 1)
        hitAbs = emu.totalLines() - rows - scrollOffset + hitRow
    }

    private fun selectionBounds(): IntArray? {
        if (!hasSelection) return null
        val aFirst = selAnchorAbs < selEndAbs || (selAnchorAbs == selEndAbs && selAnchorCol <= selEndCol)
        return if (aFirst) intArrayOf(selAnchorAbs, selAnchorCol, selEndAbs, selEndCol)
        else intArrayOf(selEndAbs, selEndCol, selAnchorAbs, selAnchorCol)
    }

    fun clearSelection() {
        val am = actionMode
        actionMode = null
        am?.finish()
        selecting = false
        if (hasSelection) { hasSelection = false; postInvalidateOnAnimation() }
    }

    private var mouseSelecting = false
    // Some Android mouse drivers deliver secondary clicks through touch DOWN/UP
    // instead of ACTION_BUTTON_PRESS; deduplicate the two dispatch paths.
    private val secondaryMouseGesture = SecondaryMouseGesture()
    private var secondaryReportTarget: TerminalEmulator? = null
    private var secondaryReportCol = 1
    private var secondaryReportRow = 1

    private fun startMouseSelection(x: Float, y: Float) {
        val emu = session?.emulator ?: return
        clearSelection()
        locate(x, y)
        if (hitAbs !in 0 until emu.totalLines()) return
        selAnchorAbs = hitAbs
        selAnchorCol = hitCol
        selEndAbs = hitAbs
        selEndCol = hitCol
        hasSelection = true
        selecting = true
        mouseSelecting = true
        invalidate()
    }

    private fun startSelection(x: Float, y: Float) {
        val emu = session?.emulator ?: return
        locate(x, y)
        if (hitAbs < 0 || hitAbs >= emu.totalLines()) return
        // select the word under the finger
        var a = hitCol
        var b = hitCol
        synchronized(emu.lock) {
            val row = emu.lineAt(hitAbs)
            fun blank(c: Int) = row.ch[c] == 0 || row.ch[c] == ' '.code
            if (!blank(hitCol)) {
                while (a > 0 && !blank(a - 1)) a--
                while (b < emu.cols - 1 && !blank(b + 1)) b++
            }
        }
        selAnchorAbs = hitAbs; selAnchorCol = a
        selEndAbs = hitAbs; selEndCol = b
        hasSelection = true
        selecting = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun selectionText(): String {
        val b = selectionBounds() ?: return ""
        val emu = session?.emulator ?: return ""
        return synchronized(emu.lock) { emu.getText(b[0], b[1], b[2], b[3]) }
    }

    private fun showSelectionMenu() {
        val old = actionMode
        actionMode = null
        suppressSelectionClear = true
        old?.finish()
        suppressSelectionClear = false
        actionMode = startActionMode(object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, 1, 0, "Copy")
                menu.add(0, 2, 1, "Paste")
                menu.add(0, 3, 2, "Select all")
                menu.add(0, 4, 3, "Share")
                if (callbacks?.contextActions(this@TerminalView)?.contains(TerminalContextMenu.Action.CAPTURE_TASK) == true)
                    menu.add(0, 5, 4, "Capture as task")
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when (item.itemId) {
                    1 -> copySelection()
                    2 -> pasteFromClipboard()
                    3 -> { selectAll(); showSelectionMenu(); return true }
                    4 -> shareSelection()
                    5 -> captureTaskSelection()
                }
                mode.finish()
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) {
                if (actionMode === mode) actionMode = null
                if (!suppressSelectionClear) clearSelection()
            }
            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                val b = selectionBounds() ?: return
                val emu = session?.emulator ?: return
                val rowOnScreen = b[0] - (emu.totalLines() - emu.rows - scrollOffset)
                val l = px(b[1]).toInt()
                val t = padV + rowOnScreen * cellH
                outRect.set(l, t, l + cellW.toInt() * 4, t + cellH)
            }
        }, ActionMode.TYPE_FLOATING)
    }

    /** Shows a real focusable popup so hardware-mouse clicks are delivered to its actions. */
    private var mouseContextPopup: PopupWindow? = null

    private fun showMouseContextMenu(x: Float, y: Float, link: String?) {
        mouseContextPopup?.dismiss()
        if (session == null) return
        val previous = actionMode
        actionMode = null
        suppressSelectionClear = true
        previous?.finish()
        suppressSelectionClear = false

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val hasClipboardText = clipboard.hasPrimaryClip() &&
            (clipboard.primaryClipDescription?.hasMimeType("text/*") == true)
        val hasSelectedText = hasSelection && selectionText().isNotEmpty()
        val supported = setOf(
            TerminalContextMenu.Action.COPY, TerminalContextMenu.Action.PASTE,
            TerminalContextMenu.Action.SELECT_ALL, TerminalContextMenu.Action.SHARE,
        ) + (callbacks?.contextActions(this) ?: emptySet()) +
            (if (callbacks != null) setOf(TerminalContextMenu.Action.OPEN_LINK) else emptySet())
        val actions = TerminalContextMenu.actions(
            TerminalContextMenu.State(
                hasSelection = hasSelectedText,
                hasClipboard = hasClipboardText,
                link = link,
                canSplit = TerminalContextMenu.Action.SPLIT_PANE in supported,
                supportedActions = supported,
            )
        )
        if (actions.isEmpty()) return
        val visibleFrame = Rect()
        getWindowVisibleDisplayFrame(visibleFrame)
        if (visibleFrame.isEmpty) return
        val width = (196 * density).roundToInt().coerceAtMost(visibleFrame.width())
        val height = ((40 * actions.size + 12) * density).roundToInt().coerceAtMost(visibleFrame.height())

        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((6 * density).roundToInt(), (6 * density).roundToInt(),
                (6 * density).roundToInt(), (6 * density).roundToInt())
            background = GradientDrawable().apply {
                setColor(Color.rgb(38, 40, 46))
                cornerRadius = 10f * density
                setStroke((1 * density).roundToInt(), Color.rgb(90, 94, 104))
            }
            elevation = 12f * density
        }

        lateinit var popup: PopupWindow
        fun runAction(action: TerminalContextMenu.Action) {
            when (action) {
                TerminalContextMenu.Action.COPY -> copySelection()
                TerminalContextMenu.Action.PASTE -> pasteFromClipboard()
                TerminalContextMenu.Action.SELECT_ALL -> {
                    selectAll()
                    showSelectionMenu()
                    return
                }
                TerminalContextMenu.Action.SHARE -> shareSelection()
                TerminalContextMenu.Action.CAPTURE_TASK -> captureTaskSelection()
                TerminalContextMenu.Action.OPEN_LINK -> link?.let { callbacks?.onUrlTapped(it) }
                else -> callbacks?.onContextAction(action, link, this)
            }
        }
        for (action in actions) {
            val item = TextView(context).apply {
                text = TerminalContextMenu.label(action)
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * density).roundToInt(), 0, (24 * density).roundToInt(), 0)
                minHeight = (40 * density).roundToInt()
                isClickable = true
                setOnClickListener {
                    popup.dismiss()
                    runAction(action)
                }
                setBackgroundResource(android.R.drawable.list_selector_background)
            }
            menu.addView(item, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            addView(menu, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        popup = PopupWindow(scroll, width, height, true).apply {
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            setOnDismissListener {
                if (mouseContextPopup === this) mouseContextPopup = null
            }
        }
        mouseContextPopup = popup

        val location = IntArray(2)
        getLocationOnScreen(location)
        val screenX = (location[0] + x.roundToInt()).coerceIn(visibleFrame.left, visibleFrame.right - width)
        val screenY = (location[1] + y.roundToInt()).coerceIn(visibleFrame.top, visibleFrame.bottom - height)
        // Convert screen coordinates into offsets anchored to this terminal's
        // window, rather than assuming it fills the external display.
        popup.showAsDropDown(this, screenX - location[0], screenY - location[1] - this.height,
            Gravity.LEFT)
    }

    fun selectAll() {
        val emu = session?.emulator ?: return
        synchronized(emu.lock) {
            val last = (emu.totalLines() - 1).coerceAtLeast(0)
            selAnchorAbs = 0
            selAnchorCol = 0
            selEndAbs = last
            selEndCol = (emu.cols - 1).coerceAtLeast(0)
            hasSelection = true
            selecting = false
        }
        invalidate()
    }

    private fun captureTaskSelection() {
        val text = selectionText()
        if (text.isNotEmpty()) callbacks?.onCaptureTask(text)
    }

    fun shareSelection() {
        val text = selectionText()
        if (text.isEmpty()) return
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, text)
        }
        try {
            context.startActivity(android.content.Intent.createChooser(intent, "Share terminal text")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    fun consumeBackPress(): Boolean {
        if (hasSelection) { clearSelection(); return true }
        if (scrollOffset != 0) { snapToBottom(); return true }
        return false
    }

    fun copySelection() {
        val text = selectionText()
        if (text.isNotEmpty()) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        }
    }

    private var searchQuery = ""
    private var searchAbs = -1
    private var searchCol = 0

    fun findInTerminal(query: String, forward: Boolean = true): Boolean {
        val emu = session?.emulator ?: return false
        val normalized = query.trim()
        if (normalized.isEmpty()) return false
        if (normalized != searchQuery) {
            searchQuery = normalized
            searchAbs = synchronized(emu.lock) { if (forward) 0 else emu.totalLines() - 1 }
            searchCol = if (forward) 0 else emu.cols
        }
        val match = emu.findText(normalized, searchAbs, searchCol, forward)
        if (match == null) return false
        searchAbs = match.first
        searchCol = match.second + if (forward) 1 else 0
        clearSelection()
        synchronized(emu.lock) {
            selAnchorAbs = match.first
            selAnchorCol = match.second
            selEndAbs = match.first
            selEndCol = (match.second + normalized.length - 1).coerceIn(0, emu.cols - 1)
            hasSelection = true
            scrollOffset = (emu.totalLines() - emu.rows - searchAbs).coerceIn(0, emu.historySize())
        }
        postInvalidateOnAnimation()
        return true
    }

    fun copyAll() {
        val emu = session?.emulator ?: return
        val text = emu.getText(0, 0, emu.totalLines() - 1, emu.cols - 1)
        if (text.isNotEmpty()) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        }
    }

    /** Snapshot the viewport's current ring index and stable line serial atomically. */
    fun visibleTopBookmarkPosition(): Pair<Int, Long> {
        val emu = session?.emulator ?: return Pair(0, 0L)
        return synchronized(emu.lock) {
            val absolute = (emu.totalLines() - emu.rows - scrollOffset).coerceAtLeast(0)
            Pair(absolute, emu.totalPushed - emu.historySize() + absolute)
        }
    }

    /** Navigate only while the original line is still retained in the scrollback ring. */
    fun scrollToLineSerial(lineSerial: Long): Boolean {
        val emu = session?.emulator ?: return false
        val found = synchronized(emu.lock) {
            val absoluteLine = dev.clydevibe.term.TerminalBookmarkRules.currentLineIndex(
                lineSerial, emu.totalPushed, emu.historySize(), emu.totalLines()
            ) ?: return@synchronized false
            scrollOffset = (emu.totalLines() - emu.rows - absoluteLine).coerceIn(0, emu.historySize())
            true
        }
        if (!found) return false
        clearSelection()
        postInvalidateOnAnimation()
        return true
    }

    fun scrollToTop() {
        val emu = session?.emulator ?: return
        scrollOffset = emu.historySize()
        postInvalidateOnAnimation()
    }

    fun scrollToBottom() = snapToBottom()

    fun pasteFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString() ?: return
        snapToBottom()
        session?.emulator?.paste(text)
    }

    /** Finds an http(s) URL under the given cell, following soft-wrapped lines. */
    private fun urlAt(abs: Int, col: Int): String? {
        val emu = session?.emulator ?: return null
        synchronized(emu.lock) {
            val total = emu.totalLines()
            if (abs < 0 || abs >= total) return null
            var start = abs
            while (start > 0 && emu.lineAt(start - 1).wrapped) start--
            var end = abs
            while (end < total - 1 && emu.lineAt(end).wrapped) end++
            val sb = StringBuilder()
            var tapIdx = -1
            for (y in start..end) {
                val row = emu.lineAt(y)
                for (x in 0 until row.cols) {
                    if ((row.at[x].toInt() and ATTR_WIDE_TAIL) != 0) continue
                    if (y == abs && x == col) tapIdx = sb.length
                    val c = row.ch[x]
                    if (c == 0) sb.append(' ') else sb.appendCodePoint(c)
                }
            }
            if (tapIdx < 0) return null
            for (m in URL_REGEX.findAll(sb)) {
                if (tapIdx in m.range) return m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '\'', '"')
            }
            return null
        }
    }

    // =========================================================================================
    // Touch
    // =========================================================================================

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { flingV = 0f; removeCallbacks(flingTask); return true }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            handleTap(e.x, e.y)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (session?.emulator?.mouseMode != 0) return false
            startSelection(e.x, e.y)
            selecting = false
            showSelectionMenu()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            scrollPixels(-dy, e2.x, e2.y)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            flingV = vy
            flingX = e2.x; flingY = e2.y
            postOnAnimation(flingTask)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            startSelection(e.x, e.y)
            if (selecting) {
                val cancel = MotionEvent.obtain(e)
                cancel.action = MotionEvent.ACTION_CANCEL
                this@TerminalView.gestureCancel(cancel)
                cancel.recycle()
            }
        }
    })

    private fun gestureCancel(e: MotionEvent) { gestures.onTouchEvent(e) }

    private var flingX = 0f
    private var flingY = 0f
    private val flingTask = object : Runnable {
        override fun run() {
            if (abs(flingV) < 60f) return
            scrollPixels(flingV * 0.016f, flingX, flingY)
            flingV *= 0.94f
            postOnAnimation(this)
        }
    }

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val target = ((fontSizeSp * d.scaleFactor) * 2f).roundToInt() / 2f
            if (target != fontSizeSp) {
                fontSizeSp = target
                callbacks?.onFontSizeChanged(fontSizeSp)
            }
            return true
        }
    })

    private fun handleSecondaryPress(ev: MotionEvent, touch: Boolean) {
        val emu = session?.emulator
        val press = secondaryMouseGesture.press(touch,
            shift = (ev.metaState and KeyEvent.META_SHIFT_ON) != 0,
            reporting = emu != null && emu.mouseMode != 0)
        if (press.releasePrevious) reportSecondaryRelease()
        when (press.route) {
            SecondaryMouseGesture.Route.MENU -> {
                locate(ev.x, ev.y)
                showMouseContextMenu(ev.x, ev.y, urlAt(hitAbs, hitCol))
            }
            SecondaryMouseGesture.Route.TERMINAL -> {
                if (emu == null) return
                locate(ev.x, ev.y)
                secondaryReportTarget = emu
                secondaryReportCol = hitCol + 1
                secondaryReportRow = hitRow + 1
                emu.sendMouse(2, secondaryReportCol, secondaryReportRow, release = false, motion = false)
            }
            else -> Unit
        }
    }

    private fun reportSecondaryRelease(ev: MotionEvent? = null) {
        val target = secondaryReportTarget ?: return
        secondaryReportTarget = null
        if (ev != null && target === session?.emulator) {
            locate(ev.x, ev.y)
            secondaryReportCol = hitCol + 1
            secondaryReportRow = hitRow + 1
        }
        target.sendMouse(2, secondaryReportCol, secondaryReportRow, release = true, motion = false)
    }

    private fun cancelSecondaryGesture() {
        if (secondaryMouseGesture.cancel()) reportSecondaryRelease()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (ev.buttonState and MotionEvent.BUTTON_SECONDARY != 0) {
                        handleSecondaryPress(ev, touch = true)
                        return true
                    }
                    cancelSecondaryGesture()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val release = secondaryMouseGesture.release(touch = true)
                    if (release.consumed) {
                        if (release.report) reportSecondaryRelease(ev)
                        return true
                    }
                }
            }
        }
        if (ev.isFromSource(android.view.InputDevice.SOURCE_MOUSE) &&
            session?.emulator?.mouseMode == 0) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (ev.buttonState and MotionEvent.BUTTON_PRIMARY != 0) {
                        startMouseSelection(ev.x, ev.y)
                        if (mouseSelecting) return true
                    }
                }
                MotionEvent.ACTION_MOVE -> if (mouseSelecting) {
                    locate(ev.x, ev.y)
                    selEndAbs = hitAbs
                    selEndCol = hitCol
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> if (mouseSelecting) {
                    mouseSelecting = false
                    selecting = false
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> if (mouseSelecting) {
                    mouseSelecting = false
                    selecting = false
                    return true
                }
            }
        }
        scaler.onTouchEvent(ev)
        if (scaler.isInProgress) return true
        if (selecting) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    locate(ev.x, ev.y)
                    selEndAbs = hitAbs
                    selEndCol = hitCol
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    selecting = false
                    showSelectionMenu()
                }
            }
            return true
        }
        return gestures.onTouchEvent(ev) || super.onTouchEvent(ev)
    }

    override fun onGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_SCROLL) {
            val v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (v != 0f) { scrollLines((v * 3).roundToInt(), ev.x, ev.y); return true }
        }
        if (ev.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            val emu = session?.emulator
            when (ev.actionMasked) {
                MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                    val release = ev.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE
                    val actionButton = ev.actionButton
                    val button = when {
                        actionButton == MotionEvent.BUTTON_PRIMARY ||
                            (actionButton == 0 && ev.buttonState and MotionEvent.BUTTON_PRIMARY != 0) -> 0
                        actionButton == MotionEvent.BUTTON_TERTIARY ||
                            (actionButton == 0 && ev.buttonState and MotionEvent.BUTTON_TERTIARY != 0) -> 1
                        actionButton == MotionEvent.BUTTON_SECONDARY ||
                            (actionButton == 0 && ev.buttonState and MotionEvent.BUTTON_SECONDARY != 0) -> 2
                        else -> -1
                    }
                    // Secondary click opens clipboard actions; Shift+right-click is
                    // passed through to terminal applications that use mouse reporting.
                    if (button == 2) {
                        if (release) {
                            if (secondaryMouseGesture.release(touch = false).report) reportSecondaryRelease(ev)
                        } else handleSecondaryPress(ev, touch = false)
                        return true
                    }
                    if (emu != null && emu.mouseMode != 0 && button >= 0) {
                        locate(ev.x, ev.y)
                        emu.sendMouse(button, hitCol + 1, hitRow + 1, release, false)
                        return true
                    }
                }
                MotionEvent.ACTION_HOVER_MOVE -> {
                    if (emu != null && emu.mouseMode == 1003) {
                        locate(ev.x, ev.y)
                        emu.sendMouse(0, hitCol + 1, hitRow + 1, false, true)
                        return true
                    }
                }
            }
        }
        return super.onGenericMotionEvent(ev)
    }

    private fun handleTap(x: Float, y: Float) {
        val emu = session?.emulator
        if (hasSelection) { clearSelection(); return }
        if (emu != null && emu.mouseMode != 0) {
            locate(x, y)
            emu.sendMouse(0, hitCol + 1, hitRow + 1, release = false, motion = false)
            emu.sendMouse(0, hitCol + 1, hitRow + 1, release = true, motion = false)
            showKeyboard()
            return
        }
        locate(x, y)
        urlAt(hitAbs, hitCol)?.let { callbacks?.onUrlTapped(it); return }
        showKeyboard()
    }

    private fun scrollPixels(deltaDown: Float, x: Float, y: Float) {
        scrollAccum += deltaDown
        val lines = (scrollAccum / cellH).toInt()
        if (lines != 0) {
            scrollAccum -= lines * cellH
            scrollLines(lines, x, y)
        }
    }

    /** [lines] > 0 scrolls toward older output. */
    private fun scrollLines(lines: Int, x: Float, y: Float) {
        val s = session ?: return
        val emu = s.emulator
        when {
            emu.mouseMode != 0 -> {
                locate(x, y)
                repeat(abs(lines)) { emu.sendMouse(if (lines > 0) 64 else 65, hitCol + 1, hitRow + 1, release = false, motion = false) }
            }
            emu.altScreen -> {
                val key = if (lines > 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                val seq = KeyEncoder.special(key, 0, emu.appCursorKeys) ?: return
                repeat(abs(lines)) { s.write(seq) }
            }
            else -> {
                synchronized(emu.lock) { scrollOffset = (scrollOffset + lines).coerceIn(0, emu.historySize()) }
                postInvalidateOnAnimation()
            }
        }
    }

    private fun snapToBottom() {
        if (scrollOffset != 0) { scrollOffset = 0; postInvalidateOnAnimation() }
    }

    // =========================================================================================
    // Keyboard & IME
    // =========================================================================================

    fun showKeyboard() {
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(this, 0)
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        session?.emulator?.reportFocus(gainFocus)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, true) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                composing = ""
                sendTyped(text.toString())
                editable?.clear()
                return true
            }

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                composing = text.toString()
                return true
            }

            override fun finishComposingText(): Boolean {
                if (composing.isNotEmpty()) { val c = composing; composing = ""; sendTyped(c) }
                editable?.clear()
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (composing.isNotEmpty()) { composing = ""; return true }
                repeat(beforeLength) { sendKey(KeyEvent.KEYCODE_DEL) }
                repeat(afterLength) { sendKey(KeyEvent.KEYCODE_FORWARD_DEL) }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) handleKeyDown(event.keyCode, event)
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                sendKey(KeyEvent.KEYCODE_ENTER)
                return true
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handleKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        isConsumedKey(keyCode) || super.onKeyUp(keyCode, event)

    private fun isConsumedKey(keyCode: Int) =
        keyCode != KeyEvent.KEYCODE_BACK && keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            keyCode != KeyEvent.KEYCODE_VOLUME_DOWN && KeyEvent.isModifierKey(keyCode)

    private fun stickyMods(): Int =
        (if (ctrlState != 0) KeyEncoder.CTRL else 0) or (if (altState != 0) KeyEncoder.ALT else 0)

    private fun consumeSticky() {
        var changed = false
        if (ctrlState == 1) { ctrlState = 0; changed = true }
        if (altState == 1) { altState = 0; changed = true }
        if (changed) callbacks?.onModifiersChanged()
    }

    private fun handleKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_POWER
        ) return false
        if (KeyEvent.isModifierKey(keyCode)) return true
        val s = session ?: return false

        if (event.isCtrlPressed && event.isShiftPressed) {
            if (keyCode == KeyEvent.KEYCODE_C) { copySelection(); return true }
            if (keyCode == KeyEvent.KEYCODE_V) { pasteFromClipboard(); return true }
        }

        var mods = stickyMods()
        if (event.isShiftPressed) mods = mods or KeyEncoder.SHIFT
        if (event.isAltPressed) mods = mods or KeyEncoder.ALT
        if (event.isCtrlPressed) mods = mods or KeyEncoder.CTRL

        snapToBottom()
        KeyEncoder.special(keyCode, mods, s.emulator.appCursorKeys, s.emulator.keyboardProtocol)?.let {
            s.write(it); consumeSticky(); return true
        }
        val cp = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
        if (cp > 0 && (cp and KeyCharacterMap.COMBINING_ACCENT) == 0) {
            s.write(KeyEncoder.text(cp, mods, s.emulator.keyboardProtocol)); consumeSticky(); return true
        }
        return false
    }

    /** Text from the soft keyboard: applies sticky Ctrl/Alt, maps newlines to Enter. */
    fun sendTyped(text: String) {
        val s = session ?: return
        if (text.isEmpty()) return
        snapToBottom()
        val mods = stickyMods()
        if (mods == 0) {
            s.write(text.replace("\r\n", "\r").replace('\n', '\r'))
        } else {
            val sb = StringBuilder()
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                sb.append(KeyEncoder.text(cp, if (i == 0) mods else 0, s.emulator.keyboardProtocol))
                i += Character.charCount(cp)
            }
            s.write(sb.toString())
            consumeSticky()
        }
    }

    /** Sends a special key (used by the extra-keys row and the IME). */
    fun sendKey(keyCode: Int, extraMods: Int = 0) {
        val s = session ?: return
        snapToBottom()
        val seq = KeyEncoder.special(
            keyCode,
            stickyMods() or extraMods,
            s.emulator.appCursorKeys,
            s.emulator.keyboardProtocol,
        ) ?: return
        s.write(seq)
        consumeSticky()
    }

    fun sendRaw(text: String) {
        snapToBottom()
        session?.write(text)
    }

    fun cycleCtrl() { ctrlState = (ctrlState + 1) % 3; callbacks?.onModifiersChanged() }
    fun cycleAlt() { altState = (altState + 1) % 3; callbacks?.onModifiersChanged() }

    override fun onDetachedFromWindow() {
        cancelSecondaryGesture()
        mouseContextPopup?.dismiss()
        removeCallbacks(flingTask)
        super.onDetachedFromWindow()
    }

    companion object {
        private val URL_REGEX = Regex("""https?://[^\s<>"'`│]+""")
    }
}
