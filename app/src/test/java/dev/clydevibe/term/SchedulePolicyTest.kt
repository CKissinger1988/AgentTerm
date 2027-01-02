package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SchedulePolicyTest {

    @Test fun workWindow_oneShot_withinWindow_allowed() {
        val window = SchedulePolicy.WorkWindow(
            startInstantMs = 1000L,
            endInstantMs = 3600000L,
            dayOfWeek = 0,
            description = "Morning work session",
            repeat = null
        )
        val eval = SchedulePolicy.evaluateStart(window, 2000L)
        assertTrue(eval.allowed)
        assertTrue(eval.reason.contains("Within one-shot work window"))
    }

    @Test fun workWindow_oneShot_outsideWindow_notAllowed() {
        val window = SchedulePolicy.WorkWindow(
            startInstantMs = 1000L,
            endInstantMs = 3600000L,
            dayOfWeek = 0,
            description = "Morning work session",
            repeat = null
        )
        val eval = SchedulePolicy.evaluateStart(window, 5000L) // past the window
        assertFalse(eval.allowed)
        assertTrue(eval.reason.contains("Outside scheduled work window"))
    }

    @Test fun workWindow_repeatingDaily_withinWindow_allowed() {
        val window = SchedulePolicy.WorkWindow(
            startInstantMs = 1000L,
            endInstantMs = 2000L,
            dayOfWeek = 1, // Monday
            description = "Monday session",
            repeat = SchedulePolicy.RepeatRule.DAILY
        )
        // At the start instant, should be allowed
        val eval = SchedulePolicy.evaluateStart(window, 1000L)
        assertTrue(eval.allowed)
    }

    @Test fun workWindow_repeatingWeekly_withinWindow_allowed() {
        val window = SchedulePolicy.WorkWindow(
            startInstantMs = 1000L,
            endInstantMs = 2000L,
            dayOfWeek = 2, // Tuesday
            description = "Tuesday session",
            repeat = SchedulePolicy.RepeatRule.WEEKLY
        )
        val eval = SchedulePolicy.evaluateStart(window, 1000L)
        assertTrue(eval.allowed)
    }

    @Test fun isDeadlinePassed_true() {
        assertTrue(SchedulePolicy.isDeadlinePassed(1000L, 1500L))
    }

    @Test fun isDeadlinePassed_false() {
        assertFalse(SchedulePolicy.isDeadlinePassed(1000L, 500L))
    }

    @Test fun deadlineResult_creation() {
        val result = SchedulePolicy.DeadlineResult(
            isPassed = true,
            timeRemainingMs = 60000L,
            message = "On track"
        )
        assertTrue(result.isPassed)
        assertEquals(60000L, result.timeRemainingMs)
        assertEquals("On track", result.message)
    }
}