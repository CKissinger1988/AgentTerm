package dev.clydevibe

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * IDE-style sidebar: a slim icon activity bar and one collapsible section panel.
 * Activity items are text/icon surfaces, not raised Android buttons.
 */
class WorkspaceSidebar(context: Context) : LinearLayout(context) {
    private val activityBar = LinearLayout(context)
    private val panel = LinearLayout(context)
    private val panelTitle = TextView(context)
    private val panelBody = LinearLayout(context)
    private val sections = linkedMapOf<String, View>()
    private val activityItems = linkedMapOf<String, TextView>()
    private var activeSection: String? = null
    var isPanelVisible: Boolean = true
        private set

    init {
        orientation = HORIZONTAL
        setBackgroundColor(0xFF0B0F14.toInt())
        activityBar.orientation = VERTICAL
        activityBar.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        activityBar.setPadding(0, dp(8), 0, dp(8))
        activityBar.setBackgroundColor(0xFF0D131B.toInt())
        addView(activityBar, LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT))

        panel.orientation = VERTICAL
        panel.setBackgroundColor(0xFF111923.toInt())
        panelTitle.textSize = 11f
        panelTitle.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        panelTitle.letterSpacing = .10f
        panelTitle.setTextColor(0xFF9FB2C7.toInt())
        panelTitle.gravity = Gravity.CENTER_VERTICAL
        panelTitle.setPadding(dp(16), 0, dp(8), 0)
        panel.addView(panelTitle, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
        val divider = View(context).apply { setBackgroundColor(0xFF253342.toInt()) }
        panel.addView(divider, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        panelBody.orientation = VERTICAL
        panel.addView(panelBody, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(panel, LayoutParams(dp(268), ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun addSection(key: String, glyph: String, label: String, content: View) {
        sections[key] = content
        val item = TextView(context).apply {
            text = glyph
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(0xFF8293A6.toInt())
            contentDescription = label
            tooltipText = label
            isClickable = true
            isFocusable = true
            minHeight = dp(48)
            setOnClickListener {
                if (activeSection == key && isPanelVisible) collapsePanel() else showSection(key)
            }
        }
        activityItems[key] = item
        activityBar.addView(item, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
    }

    fun showSection(key: String) {
        val content = sections[key] ?: return
        activeSection = key
        isPanelVisible = true
        panel.visibility = VISIBLE
        updateOuterWidth(dp(316))
        panelTitle.text = key.uppercase()
        panelBody.removeAllViews()
        (content.parent as? ViewGroup)?.removeView(content)
        panelBody.addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        updateActivityItems()
        requestLayout()
    }

    fun collapsePanel() {
        isPanelVisible = false
        panel.visibility = GONE
        updateOuterWidth(dp(48))
        updateActivityItems()
        requestLayout()
    }

    private fun updateActivityItems() {
        activityItems.forEach { (key, item) ->
            val selected = key == activeSection && isPanelVisible
            item.setTextColor(if (selected) 0xFF8BD5FF.toInt() else 0xFF8293A6.toInt())
            item.background = if (selected) GradientDrawable().apply {
                setColor(0xFF172633.toInt())
                setStroke(dp(1), 0xFF31536B.toInt())
                cornerRadius = dp(8).toFloat()
            } else null
            item.alpha = if (selected) 1f else .82f
        }
    }

    private fun updateOuterWidth(width: Int) {\n        layoutParams?.let { params -> if (params.width != width) { params.width = width; layoutParams = params } }\n    }\n\n    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
