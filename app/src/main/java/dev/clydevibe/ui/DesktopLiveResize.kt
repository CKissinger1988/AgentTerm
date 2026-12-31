package dev.clydevibe.ui

/** Decide whether a running LXQt session should request a new bounded framebuffer. */
internal object DesktopLiveResize {
    fun shouldResize(sessionReady: Boolean, currentGeometry: String?, nextGeometry: String): Boolean {
        if (!sessionReady) return false
        if (nextGeometry.isBlank()) return false
        return currentGeometry != nextGeometry
    }

    fun parse(geometry: String): Pair<Int, Int>? {
        val parts = geometry.split('x')
        if (parts.size != 2) return null
        val width = parts[0].toIntOrNull() ?: return null
        val height = parts[1].toIntOrNull() ?: return null
        if (width !in 1024..2560 || height !in 720..1440) return null
        return width to height
    }
}
