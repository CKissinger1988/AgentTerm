package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceUxPolicyTest {

    @Test fun defaultDestinations_areThree() {
        val dests = WorkspaceUxPolicy.defaultDestinations
        assertEquals(3, dests.size)
        assertTrue(dests.contains(WorkspaceUxPolicy.Destination.WORK))
        assertTrue(dests.contains(WorkspaceUxPolicy.Destination.AGENTS))
        assertTrue(dests.contains(WorkspaceUxPolicy.Destination.ACTIVITY))
    }

    @Test fun isValidDestination_returnsTrueForKnown() {
        assertTrue(WorkspaceUxPolicy.isValidDestination(WorkspaceUxPolicy.Destination.WORK))
        assertTrue(WorkspaceUxPolicy.isValidDestination(WorkspaceUxPolicy.Destination.AGENTS))
        assertTrue(WorkspaceUxPolicy.isValidDestination(WorkspaceUxPolicy.Destination.ACTIVITY))
    }

    @Test fun primaryActionFor_returnsNonEmpty() {
        for (state in WorkspaceUxPolicy.TaskStateLabel.values()) {
            assertNotNull(WorkspaceUxPolicy.primaryActionFor(state))
            assertTrue(WorkspaceUxPolicy.primaryActionFor(state).isNotEmpty())
        }
    }

    @Test fun shouldReveal_onlyFromMatchingDestination() {
        assertTrue(WorkspaceUxPolicy.shouldReveal(
            WorkspaceUxPolicy.AdvancedCapability.FAILOVER_RULES, WorkspaceUxPolicy.Destination.AGENTS))
        assertFalse(WorkspaceUxPolicy.shouldReveal(
            WorkspaceUxPolicy.AdvancedCapability.FAILOVER_RULES, WorkspaceUxPolicy.Destination.WORK))
        assertFalse(WorkspaceUxPolicy.shouldReveal(
            WorkspaceUxPolicy.AdvancedCapability.FAILOVER_RULES, WorkspaceUxPolicy.Destination.ACTIVITY))

        assertTrue(WorkspaceUxPolicy.shouldReveal(
            WorkspaceUxPolicy.AdvancedCapability.SCHEDULES, WorkspaceUxPolicy.Destination.WORK))
        assertFalse(WorkspaceUxPolicy.shouldReveal(
            WorkspaceUxPolicy.AdvancedCapability.SCHEDULES, WorkspaceUxPolicy.Destination.AGENTS))

        assertTrue(WorkspaceUxPolicy.shouldReveal(
            WorkspaceUxPolicy.AdvancedCapability.PORTABILITY_CONTROLS, WorkspaceUxPolicy.Destination.ACTIVITY))
        assertFalse(WorkspaceUxPolicy.shouldReveal(
            WorkspaceUxPolicy.AdvancedCapability.PORTABILITY_CONTROLS, WorkspaceUxPolicy.Destination.WORK))
    }

    @Test fun progressiveDisclosure_hiddenByDefault() {
        for (cap in WorkspaceUxPolicy.AdvancedCapability.values()) {
            val result = ProgressiveDisclosure.check(cap, WorkspaceUxPolicy.Destination.WORK, ownerEnabled = false)
            // Only capabilities whose revealFrom matches WORK should even be considered
            if (cap.revealFrom == WorkspaceUxPolicy.Destination.WORK) {
                assertFalse("Should be hidden by default: ${cap.label}", result.revealed)
                assertNotNull(result.reason)
            } else {
                assertFalse("Should be hidden from wrong destination: ${cap.label}", result.revealed)
                assertNotNull(result.reason)
            }
        }
    }

    @Test fun progressiveDisclosure_ownerEnabled_reveals() {
        val result = ProgressiveDisclosure.check(
            WorkspaceUxPolicy.AdvancedCapability.SCHEDULES,
            WorkspaceUxPolicy.Destination.WORK,
            ownerEnabled = true
        )
        assertTrue("SCHEDULES should be revealed from WORK with owner enabled", result.revealed)
        assertNull(result.reason)
        assertEquals("Schedules", result.capability)
    }

    @Test fun progressiveDisclosure_wrongDestination_notRevealed() {
        val result = ProgressiveDisclosure.check(
            WorkspaceUxPolicy.AdvancedCapability.SCHEDULES,
            WorkspaceUxPolicy.Destination.AGENTS,
            ownerEnabled = true
        )
        assertFalse("SCHEDULES should not be revealed from AGENTS", result.revealed)
        assertNotNull(result.reason)
    }

    @Test fun firstRunGuidance_defaultEntries_areValid() {
        val entries = FirstRunGuidance.defaultEntries
        assertTrue(entries.isNotEmpty())
        for (entry in entries) {
            assertTrue(FirstRunGuidance.validateKey(entry.key))
            assertTrue(FirstRunGuidance.validateTitle(entry.title))
            assertTrue(FirstRunGuidance.validateAction(entry.action))
            assertTrue(entry.dismissible)
        }
    }

    @Test fun firstRunGuidance_invalidKey_rejected() {
        assertFalse(FirstRunGuidance.validateKey(""))
        assertFalse(FirstRunGuidance.validateKey("a".repeat(65)))
        assertFalse(FirstRunGuidance.validateKey("invalid-key!")) // special char
        assertTrue(FirstRunGuidance.validateKey("setup_profile"))
        assertTrue(FirstRunGuidance.validateKey("create_task_01"))
    }

    @Test fun firstRunGuidance_invalidTitle_rejected() {
        assertFalse(FirstRunGuidance.validateTitle(""))
        assertFalse(FirstRunGuidance.validateTitle("a".repeat(129)))
        assertTrue(FirstRunGuidance.validateTitle("Set up your agent profile"))
    }

    @Test fun firstRunGuidance_invalidAction_rejected() {
        assertFalse(FirstRunGuidance.validateAction(""))
        assertFalse(FirstRunGuidance.validateAction("a".repeat(65)))
        assertTrue(FirstRunGuidance.validateAction("Open provider setup"))
    }
}
