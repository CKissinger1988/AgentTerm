package dev.clydevibe.ui

import android.content.res.Configuration

/** Pure layout decisions shared by the terminal activity and its unit tests. */
object LayoutPolicy {
    /** Wide windows and landscape tablets switch to the desktop/DeX workstation layout. */
    fun isDesktopLayout(widthDp: Int, orientation: Int): Boolean =
        widthDp >= 720 || (widthDp >= 600 && orientation == Configuration.ORIENTATION_LANDSCAPE)

    /** The on-screen extra-key deck is for phone layouts; larger displays use hardware keys. */
    fun showPhoneExtraKeys(isDesktopLayout: Boolean, smallestScreenWidthDp: Int): Boolean =
        !isDesktopLayout && smallestScreenWidthDp < 600
}
