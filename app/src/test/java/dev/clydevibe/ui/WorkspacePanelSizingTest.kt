package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class WorkspacePanelSizingTest {
    @Test fun clampsInvalidAndExtremeRatios() {
        assertEquals(0.5f, WorkspacePanelSizing.split(Float.NaN), 0f)
        assertEquals(0.25f, WorkspacePanelSizing.split(-1f), 0f)
        assertEquals(0.75f, WorkspacePanelSizing.split(1f), 0f)
        assertEquals(0f, WorkspacePanelSizing.heightPreference(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0.65f, WorkspacePanelSizing.heightPreference(1f), 0f)
    }

    @Test fun shortWindowsNeverUseAnInvertedHeightRange() {
        assertEquals(65, WorkspacePanelSizing.heightPixels(280, 100, 120))
        assertEquals(120, WorkspacePanelSizing.heightPixels(5, 1000, 120))
        assertEquals(650, WorkspacePanelSizing.heightPixels(900, 1000, 120))
        assertEquals(1, WorkspacePanelSizing.heightPixels(280, 0, 120))
    }
}
