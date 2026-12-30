package dev.clydevibe.ui

/**
 * Android may deliver a single physical secondary click on both the touch and generic
 * motion paths. Choose the route at press time and release a forwarded button once,
 * even if Shift or mouse reporting changes before the physical release.
 */
internal class SecondaryMouseGesture {
    enum class Route { MENU, TERMINAL, IGNORE }
    data class Press(val route: Route?, val releasePrevious: Boolean = false)
    data class Release(val consumed: Boolean, val report: Boolean = false)
    private var route: Route? = null
    private var touchStarted = false
    private var released = false

    fun press(touch: Boolean, shift: Boolean, reporting: Boolean): Press {
        // A second event from the same gesture is not a new press. A new touch DOWN
        // following an unpaired DOWN (e.g. a popup swallowed UP) starts a fresh gesture.
        if (route != null && !released && !(touch && touchStarted)) {
            if (touch) touchStarted = true
            return Press(null)
        }
        val previous = route == Route.TERMINAL && !released
        route = when {
            !shift -> Route.MENU
            reporting -> Route.TERMINAL
            else -> Route.IGNORE
        }
        touchStarted = touch
        released = false
        return Press(route, previous)
    }

    fun release(touch: Boolean): Release {
        if (route == null) return Release(!touch)
        val report = route == Route.TERMINAL && !released
        released = true
        // Retain the touch gesture until its UP/CANCEL so Android cannot pass the
        // duplicate into the primary-tap or selection handling path.
        if (touch || !touchStarted) clear()
        return Release(true, report)
    }

    fun cancel(): Boolean {
        val report = route == Route.TERMINAL && !released
        clear()
        return report
    }

    private fun clear() {
        route = null
        touchStarted = false
        released = false
    }
}
