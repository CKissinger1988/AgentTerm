package dev.agentterm.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/**
 * Draws box-drawing (U+2500-257F, except double-line forms) and block-element (U+2580-259F)
 * characters as geometry so lines join seamlessly across cells regardless of the font's
 * glyph metrics or line spacing. Everything else falls back to the font.
 */
object GlyphRenderer {
    /**
     * Per code point 0x2500..0x257F, packed: left | right<<2 | up<<4 | down<<6 (0 none, 1 light,
     * 2 heavy, 3 double) | arc<<8 | diagonal<<9 (1 "/", 2 "\\", 3 "X"). Generated from the Unicode names.
     */
    private val BOX = intArrayOf(
        5, 10, 80, 160, 5, 10, 80, 160, 5, 10, 80, 160, 68, 72, 132, 136,
        65, 66, 129, 130, 20, 24, 36, 40, 17, 18, 33, 34, 84, 88, 100, 148,
        164, 104, 152, 168, 81, 82, 97, 145, 161, 98, 146, 162, 69, 70, 73, 74,
        133, 134, 137, 138, 21, 22, 25, 26, 37, 38, 41, 42, 85, 86, 89, 90,
        101, 149, 165, 102, 105, 150, 153, 106, 154, 166, 169, 170, 5, 10, 80, 160,
        15, 240, 76, 196, 204, 67, 193, 195, 28, 52, 60, 19, 49, 51, 92, 244,
        252, 83, 241, 243, 79, 197, 207, 31, 53, 63, 95, 245, 255, 324, 321, 273,
        276, 512, 1024, 1536, 1, 16, 4, 64, 2, 32, 8, 128, 9, 144, 6, 96,
    )

    private val fill = Paint()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()

    fun handles(cp: Int): Boolean {
        if (cp in 0x2580..0x259F) return true
        if (cp !in 0x2500..0x257F) return false
        val v = BOX[cp - 0x2500]
        return !(((v and 3) == 3) || (((v shr 2) and 3) == 3) || (((v shr 4) and 3) == 3) || (((v shr 6) and 3) == 3))
    }

    /** Draws [cp] into the cell rectangle using [color]. Returns false if the font should draw it. */
    fun draw(canvas: Canvas, cp: Int, left: Int, top: Int, right: Int, bottom: Int, color: Int): Boolean {
        if (!handles(cp)) return false
        fill.color = color
        if (cp >= 0x2580) { block(canvas, cp, left, top, right, bottom, color); return true }
        box(canvas, BOX[cp - 0x2500], left, top, right, bottom, color)
        return true
    }

    private fun rect(c: Canvas, l: Int, t: Int, r: Int, b: Int) {
        if (r > l && b > t) c.drawRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), fill)
    }

    private fun block(c: Canvas, cp: Int, l: Int, t: Int, r: Int, b: Int, color: Int) {
        val w = r - l
        val h = b - t
        val mx = l + w / 2
        val my = t + h / 2
        when (cp) {
            0x2580 -> rect(c, l, t, r, my)
            in 0x2581..0x2588 -> rect(c, l, b - Math.round(h * (cp - 0x2580) / 8f), r, b)
            in 0x2589..0x258F -> rect(c, l, t, l + Math.round(w * (0x2590 - cp) / 8f), b)
            0x2590 -> rect(c, mx, t, r, b)
            0x2591, 0x2592, 0x2593 -> {
                val a = when (cp) { 0x2591 -> 64; 0x2592 -> 128; else -> 192 }
                fill.color = (color and 0x00FFFFFF) or (a shl 24)
                rect(c, l, t, r, b)
            }
            0x2594 -> rect(c, l, t, r, t + Math.round(h / 8f))
            0x2595 -> rect(c, r - Math.round(w / 8f), t, r, b)
            else -> {
                // Quadrants: bit0 UL, bit1 UR, bit2 LL, bit3 LR
                val q = when (cp) {
                    0x2596 -> 4; 0x2597 -> 8; 0x2598 -> 1; 0x2599 -> 1 or 4 or 8; 0x259A -> 1 or 8
                    0x259B -> 1 or 2 or 4; 0x259C -> 1 or 2 or 8; 0x259D -> 2; 0x259E -> 2 or 4
                    else -> 2 or 4 or 8 // 0x259F
                }
                if (q and 1 != 0) rect(c, l, t, mx, my)
                if (q and 2 != 0) rect(c, mx, t, r, my)
                if (q and 4 != 0) rect(c, l, my, mx, b)
                if (q and 8 != 0) rect(c, mx, my, r, b)
            }
        }
    }

    private fun box(c: Canvas, v: Int, l: Int, t: Int, r: Int, b: Int, color: Int) {
        val w = r - l
        val h = b - t
        val lt = maxOf(1, w / 8)
        fun thick(k: Int) = when (k) { 0 -> 0; 2 -> lt * 2; else -> lt }
        val cx = l + w / 2
        val cy = t + h / 2

        val diag = (v shr 9) and 3
        if (diag != 0) {
            stroke.color = color
            stroke.strokeWidth = lt.toFloat()
            if (diag and 1 != 0) c.drawLine(r.toFloat(), t.toFloat(), l.toFloat(), b.toFloat(), stroke)
            if (diag and 2 != 0) c.drawLine(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), stroke)
            return
        }

        val kl = v and 3
        val kr = (v shr 2) and 3
        val ku = (v shr 4) and 3
        val kd = (v shr 6) and 3

        if (((v shr 8) and 1) == 1) { // rounded corner
            val rad = minOf(w, h) / 2f
            stroke.color = color
            stroke.strokeWidth = thick(maxOf(kl, kr, ku, kd)).toFloat()
            val fx = cx.toFloat()
            val fy = cy.toFloat()
            path.reset()
            val vertEnd = if (kd != 0) b.toFloat() else t.toFloat()
            val horizEnd = if (kr != 0) r.toFloat() else l.toFloat()
            val dirY = if (kd != 0) 1f else -1f
            val dirX = if (kr != 0) 1f else -1f
            path.moveTo(fx, vertEnd)
            path.lineTo(fx, fy + dirY * rad)
            path.quadTo(fx, fy, fx + dirX * rad, fy)
            path.lineTo(horizEnd, fy)
            c.drawPath(path, stroke)
            return
        }

        fill.color = color
        val vt = maxOf(thick(ku), thick(kd))   // width of the vertical stroke at the junction
        val ht = maxOf(thick(kl), thick(kr))   // height of the horizontal stroke at the junction
        if (kl != 0) { val th = thick(kl); rect(c, l, cy - th / 2, cx - vt / 2 + vt, cy - th / 2 + th) }
        if (kr != 0) { val th = thick(kr); rect(c, cx - vt / 2, cy - th / 2, r, cy - th / 2 + th) }
        if (ku != 0) { val th = thick(ku); rect(c, cx - th / 2, t, cx - th / 2 + th, cy - ht / 2 + ht) }
        if (kd != 0) { val th = thick(kd); rect(c, cx - th / 2, cy - ht / 2, cx - th / 2 + th, b) }
    }
}
