package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class SecondaryMouseGestureTest {
    @Test fun normalMouseClickOpensContextMenuOnceAndConsumesBothReleases() {
        val gesture = SecondaryMouseGesture()
        assertEquals(SecondaryMouseGesture.Route.MENU, gesture.press(true, false, true).route)
        assertNull(gesture.press(false, false, true).route)
        assertEquals(SecondaryMouseGesture.Release(true, false), gesture.release(false))
        assertEquals(SecondaryMouseGesture.Release(true, false), gesture.release(true))
        assertFalse(gesture.release(true).consumed)
    }

    @Test fun shiftClickReleasesTerminalReportEvenWhenGenericReleaseArrivesFirst() {
        val gesture = SecondaryMouseGesture()
        assertEquals(SecondaryMouseGesture.Route.TERMINAL, gesture.press(true, true, true).route)
        assertNull(gesture.press(false, false, true).route)
        assertTrue(gesture.release(false).report)
        assertEquals(SecondaryMouseGesture.Release(true, false), gesture.release(true))
        assertFalse(gesture.cancel())
    }

    @Test fun genericOnlyAndMissingTouchReleaseRecover() {
        val gesture = SecondaryMouseGesture()
        assertEquals(SecondaryMouseGesture.Route.TERMINAL, gesture.press(false, true, true).route)
        assertTrue(gesture.release(false).report)
        assertEquals(SecondaryMouseGesture.Route.MENU, gesture.press(true, false, true).route)
        val next = gesture.press(true, true, true)
        assertEquals(SecondaryMouseGesture.Route.TERMINAL, next.route)
        assertFalse(next.releasePrevious)
        assertTrue(gesture.cancel())
        assertFalse(gesture.cancel())
    }

    @Test fun newTouchReleasesStaleForwardedPressBeforeRouting() {
        val gesture = SecondaryMouseGesture()
        gesture.press(true, true, true)
        assertTrue(gesture.press(true, false, true).releasePrevious)
        assertFalse(gesture.release(true).report)
        assertEquals(SecondaryMouseGesture.Route.IGNORE, gesture.press(false, true, false).route)
        assertFalse(gesture.release(false).report)
    }
}
