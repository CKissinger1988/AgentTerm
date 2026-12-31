package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLiveResizeTest {
    @Test fun skipsResizeUntilTheDesktopSessionIsReady() {
        assertFalse(DesktopLiveResize.shouldResize(false, "1280x720", "1920x1080"))
    }

    @Test fun skipsUnchangedGeometrySoPhoneScalingStaysInPlace() {
        assertFalse(DesktopLiveResize.shouldResize(true, "1280x720", "1280x720"))
    }

    @Test fun requestsABoundedDesktopResizeWhenTheWindowGeometryChanges() {
        assertTrue(DesktopLiveResize.shouldResize(true, "1280x720", "1920x1080"))
    }

    @Test fun acceptsOnlySupportedFramebufferBounds() {
        assertEquals(1300 to 760, DesktopLiveResize.parse("1300x760"))
        assertNull(DesktopLiveResize.parse("500x400"))
        assertNull(DesktopLiveResize.parse("1920x1080x1"))
        assertNull(DesktopLiveResize.parse("wide"))
    }
}
