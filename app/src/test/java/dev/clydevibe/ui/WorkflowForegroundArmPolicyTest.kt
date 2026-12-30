package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class WorkflowForegroundArmPolicyTest {
    private val recipe = WorkflowRecipe.validate(
        "11111111-2222-3333-4444-555555555555", "Release check", listOf("build", "test"), true,
    )!!

    @Test fun scheduledArmWaitsUntilDueAndRunsOnlyForegroundCleanAndIdle() {
        val scheduled = recipe.copy(trigger = WorkflowReviewTrigger.schedule(1_000, 1))
        val arm = WorkflowForegroundArmPolicy.create("/project", scheduled, 2_000, 2_000)!!
        assertEquals(WorkflowForegroundArmPolicy.Decision.WAIT,
            decide(arm, scheduled, 2_000, foreground = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.RUN,
            decide(arm, scheduled, 61_000, foreground = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled, 61_000, foreground = false))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled, 61_000, foreground = true, dirty = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled, 61_000, foreground = true, busy = true))
    }

    @Test fun armExpiresAndAnySavedPlanOrScheduleChangeDisarms() {
        val scheduled = recipe.copy(trigger = WorkflowReviewTrigger.schedule(1_000, 1))
        val arm = WorkflowForegroundArmPolicy.create("/project", scheduled, 10_000, 10_000)!!
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled, 61_000, foreground = true, elapsedNow = arm.expiresAtElapsedMs))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled, 1_000, foreground = true, elapsedNow = arm.expiresAtElapsedMs))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled.copy(name = "Changed"), 61_000, foreground = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled.copy(steps = listOf("test", "build")), 61_000, foreground = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled.copy(reviewBetweenSteps = false), 61_000, foreground = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, scheduled.copy(trigger = scheduled.trigger?.copy(dueAt = 70_000)), 61_000, foreground = true))
    }

    @Test fun eventArmRunsOnlyForItsForegroundDueIdentity() {
        val event = recipe.copy(trigger = WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.BUILD_SUCCESS))
        assertNull(WorkflowForegroundArmPolicy.create("/project", event, 10_000, 10_000))
        val due = event.copy(trigger = event.trigger?.copy(dueAt = 11_000))
        val arm = WorkflowForegroundArmPolicy.create("/project", due, 11_500, 11_500)!!
        assertTrue(WorkflowForegroundArmPolicy.configurationMatches(arm, "/project", due))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, due, 12_000, foreground = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.RUN,
            decide(arm, due, 12_000, foreground = true, eventDueAt = 11_000))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, due, 12_000, foreground = true, eventDueAt = 12_000))
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, due.copy(trigger = due.trigger?.acknowledge()), 12_000, foreground = true))
    }

    @Test fun alreadyDueEventRequiresForegroundMarkerAtArming() {
        val due = recipe.copy(trigger = WorkflowReviewTrigger.Trigger(WorkflowReviewTrigger.Kind.TEST_FAILURE, 12_000))
        val arm = WorkflowForegroundArmPolicy.create("/project", due, 13_000, 13_000)!!
        assertEquals(WorkflowForegroundArmPolicy.Decision.DISARM,
            decide(arm, due, 13_000, foreground = true))
        assertEquals(WorkflowForegroundArmPolicy.Decision.RUN,
            decide(arm, due, 13_000, foreground = true, eventDueAt = 12_000))
        assertFalse(WorkflowForegroundArmPolicy.configurationMatches(arm, "/other", due))
        assertFalse(WorkflowForegroundArmPolicy.configurationMatches(arm, "/project", null))
    }

    private fun decide(
        arm: WorkflowForegroundArmPolicy.Arm,
        current: WorkflowRecipe.Recipe,
        now: Long,
        foreground: Boolean,
        dirty: Boolean = false,
        busy: Boolean = false,
        eventDueAt: Long? = null,
        elapsedNow: Long = now,
    ) = WorkflowForegroundArmPolicy.decide(
        arm, "/project", current, now, elapsedNow, foreground, dirty, busy, eventDueAt,
    )
}
