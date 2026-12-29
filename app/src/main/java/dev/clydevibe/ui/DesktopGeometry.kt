package dev.clydevibe.ui

import kotlin.math.roundToInt

/** Pick a bounded LXQt framebuffer size from the actual Android window, not the whole panel. */
internal object DesktopGeometry {
    fun forWindow(widthPx: Int, heightPx: Int, desktopLayout: Boolean): String {
        if (!desktopLayout) return "1280x720"
        if (widthPx <= 0 || heightPx <= 0) return "1440x900"
        val rawLongest = maxOf(widthPx, heightPx)
        val longest = rawLongest.coerceIn(1280, 2560)
        val shortest = minOf(widthPx, heightPx).coerceAtLeast(1)
        val aspect = (rawLongest.toFloat() / shortest.toFloat()).coerceIn(4f / 3f, 16f / 9f)
        val height = (longest / aspect).roundToInt().coerceIn(720, 1440)
        return longest.toString() + "x" + height.toString()
    }
}
