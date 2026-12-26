package dev.agentterm.term

/** Default 256-colour palette plus the theme's default fg/bg/cursor (all 0xAARRGGBB). */
object Palette {
    const val DEFAULT_FG = 0xFFE6EDF3.toInt()
    const val DEFAULT_BG = 0xFF0E1116.toInt()
    const val DEFAULT_CURSOR = 0xFF58A6FF.toInt()

    private val ANSI16 = intArrayOf(
        0xFF21262D.toInt(), 0xFFFF7B72.toInt(), 0xFF3FB950.toInt(), 0xFFD29922.toInt(),
        0xFF58A6FF.toInt(), 0xFFBC8CFF.toInt(), 0xFF39C5CF.toInt(), 0xFFB1BAC4.toInt(),
        0xFF6E7681.toInt(), 0xFFFFA198.toInt(), 0xFF56D364.toInt(), 0xFFE3B341.toInt(),
        0xFF79C0FF.toInt(), 0xFFD2A8FF.toInt(), 0xFF56D4DD.toInt(), 0xFFF0F6FC.toInt(),
    )

    fun defaults(): IntArray {
        val p = IntArray(256)
        for (i in 0 until 16) p[i] = ANSI16[i]
        val lv = intArrayOf(0, 95, 135, 175, 215, 255)
        for (i in 0 until 216) {
            val r = lv[i / 36]
            val g = lv[(i / 6) % 6]
            val b = lv[i % 6]
            p[16 + i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        for (i in 0 until 24) {
            val v = 8 + i * 10
            p[232 + i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return p
    }
}
