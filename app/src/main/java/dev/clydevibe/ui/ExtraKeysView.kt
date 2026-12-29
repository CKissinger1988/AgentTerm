package dev.clydevibe.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView

/** A scrollable row of keys that phone keyboards lack: Esc, Ctrl, Alt, arrows, Tab, Fn, ... */
class ExtraKeysView(context: Context, private var term: TerminalView) : HorizontalScrollView(context) {

    private val density = resources.displayMetrics.density
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private var ctrlBtn: TextView? = null
    private var altBtn: TextView? = null

    private val bg = 0xFF10151D.toInt()
    private val keyBg = 0xFF1B2531.toInt()
    private val activeBg = 0xFF164A68.toInt()
    private val lockedBg = 0xFF634B1D.toInt()

    private fun surface(color: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 9f * density
        if (stroke != null) setStroke((1 * density).toInt(), stroke)
    }

    init {
        setBackgroundColor(bg)
        setPadding((4 * density).toInt(), (3 * density).toInt(), (4 * density).toInt(), (3 * density).toInt())
        isHorizontalScrollBarEnabled = false
        addView(row)

        key("ESC") { term.sendKey(KeyEvent.KEYCODE_ESCAPE) }
        ctrlBtn = key("CTRL") { term.cycleCtrl() }
        altBtn = key("ALT") { term.cycleAlt() }
        key("TAB") { term.sendKey(KeyEvent.KEYCODE_TAB) }
        key("←", repeat = true) { term.sendKey(KeyEvent.KEYCODE_DPAD_LEFT) }
        key("↓", repeat = true) { term.sendKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        key("↑", repeat = true) { term.sendKey(KeyEvent.KEYCODE_DPAD_UP) }
        key("→", repeat = true) { term.sendKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        key("Ctrl+A") { term.sendRaw("\u0001") }
        key("Ctrl+C") { term.sendRaw("\u0003") }
        key("Ctrl+D") { term.sendRaw("\u0004") }
        key("Ctrl+E") { term.sendRaw("\u0005") }
        key("Ctrl+Z") { term.sendRaw("\u001a") }
        key("⏎ nl") { term.sendRaw("\n") }          // newline without submitting (Ctrl+J)
        key("⌫", repeat = true) { term.sendKey(KeyEvent.KEYCODE_DEL) }
        key("HOME") { term.sendKey(KeyEvent.KEYCODE_MOVE_HOME) }
        key("END") { term.sendKey(KeyEvent.KEYCODE_MOVE_END) }
        key("PGUP", repeat = true) { term.sendKey(KeyEvent.KEYCODE_PAGE_UP) }
        key("PGDN", repeat = true) { term.sendKey(KeyEvent.KEYCODE_PAGE_DOWN) }
        for (c in listOf("/", "-", "|", "~", "`", "$", "\\", "_")) key(c) { term.sendTyped(c) }
        val fn = key("Fn") { }
        fn.setOnClickListener { showFnMenu(fn) }
        key("PASTE") { term.pasteFromClipboard() }
        refresh()
    }

    fun setTerminalView(view: TerminalView) {
        term = view
        refresh()
    }

    fun refresh() {
        style(ctrlBtn, term.ctrlState)
        style(altBtn, term.altState)
    }

    private fun style(b: TextView?, state: Int) {
        b?.background = surface(
            when (state) { 1 -> activeBg; 2 -> lockedBg; else -> keyBg },
            if (state == 0) 0xFF2A3948.toInt() else null,
        )
    }

    private fun showFnMenu(anchor: View) {
        val m = PopupMenu(context, anchor)
        val codes = KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12
        for ((i, code) in codes.withIndex()) m.menu.add(0, code, i, "F${i + 1}")
        m.setOnMenuItemClickListener { term.sendKey(it.itemId); true }
        m.show()
    }

    private fun key(label: String, repeat: Boolean = false, action: () -> Unit): TextView {
        val tablet = resources.configuration.screenLayout and
            android.content.res.Configuration.SCREENLAYOUT_SIZE_MASK >=
            android.content.res.Configuration.SCREENLAYOUT_SIZE_LARGE
        val minKeyWidth = if (tablet) 56 else 44
        val keyHeight = if (tablet) 48 else 40
        val tv = TextView(context).apply {
            text = label
            setTextColor(0xFFD7E2EE.toInt())
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            minWidth = (minKeyWidth * density).toInt()
            setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            background = surface(keyBg, 0xFF2A3948.toInt())
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "ESC" -> "Send the Escape key."
                "CTRL" -> "Cycle Ctrl off, one-shot, and locked."
                "ALT" -> "Cycle Alt off, one-shot, and locked."
                "TAB" -> "Send Tab."
                "←" -> "Send Left Arrow."
                "↓" -> "Send Down Arrow."
                "↑" -> "Send Up Arrow."
                "→" -> "Send Right Arrow."
                "Ctrl+A" -> "Send Ctrl+A to the terminal application."
                "Ctrl+C" -> "Send Ctrl+C, usually interrupting the foreground process."
                "Ctrl+D" -> "Send Ctrl+D, usually end-of-input."
                "Ctrl+E" -> "Send Ctrl+E to the terminal application."
                "Ctrl+Z" -> "Send Ctrl+Z, usually suspend the foreground process."
                "⏎ nl" -> "Send a newline without pressing Enter."
                "⌫" -> "Send Backspace."
                "HOME" -> "Send Home."
                "END" -> "Send End."
                "PGUP" -> "Send Page Up."
                "PGDN" -> "Send Page Down."
                "Fn" -> "Choose a function key from F1 through F12."
                "PASTE" -> "Paste clipboard text into the terminal."
                else -> "Type $label."
            }
        }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (keyHeight * density).toInt())
        lp.setMargins((1 * density).toInt(), (2 * density).toInt(), (1 * density).toInt(), (2 * density).toInt())
        row.addView(tv, lp)

        if (!repeat) {
            tv.setOnClickListener { action() }
        } else {
            val task = object : Runnable {
                override fun run() { action(); tv.postDelayed(this, 60) }
            }
            tv.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { v.isPressed = true; action(); v.postDelayed(task, 400) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; v.removeCallbacks(task) }
                }
                true
            }
        }
        return tv
    }
}
