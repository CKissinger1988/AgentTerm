package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopGeometryTest {
    @Test fun phonesKeepALightLandscapeDesktopFramebuffer() {
        assertEquals("1280x720", DesktopGeometry.forWindow(1080, 2400, desktopLayout = false))
    }

    @Test fun dexUsesTheActualWindowSizeAndAspectRatio() {
        assertEquals("1920x1080", DesktopGeometry.forWindow(1920, 1080, desktopLayout = true))
    }

    @Test fun resizedDexWindowDoesNotAllocateTheWholeExternalDisplay() {
        assertEquals("1280x853", DesktopGeometry.forWindow(1200, 800, desktopLayout = true))
    }

    @Test fun ultrawideDisplaysAreBoundedToTheMaximumFramebuffer() {
        assertEquals("2560x1440", DesktopGeometry.forWindow(3440, 1440, desktopLayout = true))
    }

    @Test fun missingWindowMeasurementsUseASafeFallback() {
        assertEquals("1440x900", DesktopGeometry.forWindow(0, 0, desktopLayout = true))
    }
}
