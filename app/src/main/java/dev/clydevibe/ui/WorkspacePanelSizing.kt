package dev.clydevibe.ui

internal object WorkspacePanelSizing {
    fun split(value: Float): Float = if (value.isFinite()) value.coerceIn(0.25f, 0.75f) else 0.5f
    fun heightPreference(value: Float): Float =
        if (value.isFinite()) value.coerceIn(0f, 0.65f) else 0f
    fun heightPixels(desired: Int, available: Int, minimum: Int): Int {
        val max = (available.coerceAtLeast(1) * 0.65f).toInt().coerceAtLeast(1)
        return desired.coerceIn(minimum.coerceIn(1, max), max)
    }
}
