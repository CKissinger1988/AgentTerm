package dev.agentterm.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView

/** A scrollable row of keys that phone keyboards lack: Esc, Ctrl, Alt, arrows, Tab, Fn, ... */
class ExtraKeysView(context: Context, private val term: TerminalView) : HorizontalScrollView(context) {

    private val density = resources.displayMetrics.density
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private var ctrlBtn: TextView? = null
    private var altBtn: TextView? = null

    private val bg = 0xFF161B22.toInt()
    private val keyBg = 0xFF21262D.toInt()
    private val activeBg = 0xFF1F6FEB.toInt()
    private val lockedBg = 0xFFD29922.toInt()

    init {
        setBackgroundColor(bg)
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
        key("^A") { term.sendRaw("\u0001") }
        key("^C") { term.sendRaw("\u0003") }
        key("^D") { term.sendRaw("\u0004") }
        key("^E") { term.sendRaw("\u0005") }
        key("^Z") { term.sendRaw("\u001a") }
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

    fun refresh() {
        style(ctrlBtn, term.ctrlState)
        style(altBtn, term.altState)
    }

    private fun style(b: TextView?, state: Int) {
        b?.setBackgroundColor(when (state) { 1 -> activeBg; 2 -> lockedBg; else -> keyBg })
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
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            minWidth = (minKeyWidth * density).toInt()
            setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            setBackgroundColor(keyBg)
            isClickable = true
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
