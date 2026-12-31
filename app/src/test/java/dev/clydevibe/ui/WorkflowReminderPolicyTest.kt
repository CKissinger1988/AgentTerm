package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class WorkflowReminderPolicyTest {
    private val id = "11111111-2222-3333-4444-555555555555"
    private val recipe = WorkflowRecipe.validate(id, "Release check", listOf("build", "test"))!!

    @Test fun onlyScheduledTriggersGetAlarmTimesWithBoundedCatchUp() {
        val future = WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.SCHEDULED, 60_000)
        assertEquals(60_000L, WorkflowReminderPolicy.alarmTime(future, 10_000))
        assertEquals(61_000L, WorkflowReminderPolicy.alarmTime(future, 60_000))
        assertNull(WorkflowReminderPolicy.alarmTime(future, 0))
        assertNull(WorkflowReminderPolicy.alarmTime(WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.BUILD_SUCCESS), 10))
        assertNull(WorkflowReminderPolicy.alarmTime(WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.BUILD_FAILURE), 10))
        assertNull(WorkflowReminderPolicy.alarmTime(WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.TEST_SUCCESS), 10))
        assertNull(WorkflowReminderPolicy.alarmTime(WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.TASK_SUCCESS), 10))
        assertNull(WorkflowReminderPolicy.alarmTime(WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.SCHEDULED, 0), 10))
        assertNull(WorkflowReminderPolicy.alarmTime(WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.SCHEDULED, 1), Long.MAX_VALUE))
        assertNull(WorkflowReminderPolicy.alarmTime(null, 10))
    }

    @Test fun exactAlarmModeRequiresOptInAndSystemPermission() {
        assertEquals(WorkflowReminderPolicy.AlarmMode.INEXACT,
            WorkflowReminderPolicy.alarmMode(exactRequested = false, exactAllowed = false))
        assertEquals(WorkflowReminderPolicy.AlarmMode.INEXACT,
            WorkflowReminderPolicy.alarmMode(exactRequested = false, exactAllowed = true))
        assertEquals(WorkflowReminderPolicy.AlarmMode.INEXACT,
            WorkflowReminderPolicy.alarmMode(exactRequested = true, exactAllowed = false))
        assertEquals(WorkflowReminderPolicy.AlarmMode.EXACT,
            WorkflowReminderPolicy.alarmMode(exactRequested = true, exactAllowed = true))
    }

    @Test fun dueNotificationRevalidatesStoredScheduleAndPath() {
        val scheduled = recipe.copy(trigger = WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.SCHEDULED, 5_000))
        assertNull(WorkflowReminderPolicy.dueReminder("/root/project", scheduled, 4_999))
        val due = WorkflowReminderPolicy.dueReminder("/root/project", scheduled, 5_000)!!
        assertEquals("/root/project", due.projectPath)
        assertEquals("Release check", due.recipeName)
        assertTrue(WorkflowReminderPolicy.summaryText(due).contains("No task was started"))
        assertNull(WorkflowReminderPolicy.dueReminder(" ", scheduled, 5_000))
        assertNull(WorkflowReminderPolicy.dueReminder("/root/project", recipe.copy(
            trigger = WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.TASK_FAILURE, 5_000)), 5_000))
        assertNull(WorkflowReminderPolicy.dueReminder("/root/project", recipe.copy(trigger = null), 5_000))
    }

    @Test fun notificationIdsAreStableDistinctAndAvoidWakeId() {
        val first = WorkflowReminderPolicy.notificationId("/root/one", id)
        assertEquals(first, WorkflowReminderPolicy.notificationId("/root/one", id))
        assertTrue(first > 0)
        assertNotEquals(47, first)
        assertNotEquals(first, WorkflowReminderPolicy.notificationId("/root/two", id))
    }

    @Test fun dismissOnlyMatchesTheDueTimestampShownByTheNotification() {
        val current = WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.SCHEDULED, 8_000)
        assertTrue(WorkflowReminderPolicy.isCurrentScheduledTrigger(current, 8_000))
        assertFalse(WorkflowReminderPolicy.isCurrentScheduledTrigger(current, 5_000))
        assertFalse(WorkflowReminderPolicy.isCurrentScheduledTrigger(null, 8_000))
        assertFalse(WorkflowReminderPolicy.isCurrentScheduledTrigger(
            WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.TASK_FAILURE, 8_000), 8_000))
    }
}
