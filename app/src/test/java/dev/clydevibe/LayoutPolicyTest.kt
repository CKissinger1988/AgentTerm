package dev.clydevibe

import android.content.res.Configuration
import dev.clydevibe.ui.LayoutPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutPolicyTest {
    @Test fun desktopLayoutThresholds() {
        assertFalse(LayoutPolicy.isDesktopLayout(360, Configuration.ORIENTATION_PORTRAIT))
        assertFalse(LayoutPolicy.isDesktopLayout(600, Configuration.ORIENTATION_PORTRAIT))
        assertTrue(LayoutPolicy.isDesktopLayout(600, Configuration.ORIENTATION_LANDSCAPE))
        assertTrue(LayoutPolicy.isDesktopLayout(720, Configuration.ORIENTATION_PORTRAIT))
        assertTrue(LayoutPolicy.isDesktopLayout(1024, Configuration.ORIENTATION_LANDSCAPE))
    }

    @Test fun extraKeysArePhoneOnly() {
        assertTrue(LayoutPolicy.showPhoneExtraKeys(false, 360))
        assertTrue(LayoutPolicy.showPhoneExtraKeys(false, 599))
        assertFalse(LayoutPolicy.showPhoneExtraKeys(false, 600))
        assertFalse(LayoutPolicy.showPhoneExtraKeys(true, 360))
    }
}
