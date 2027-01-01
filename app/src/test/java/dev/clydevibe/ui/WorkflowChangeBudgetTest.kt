package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class WorkflowChangeBudgetTest {
    private val measurement = WorkflowChangeBudget.Measurement("a".repeat(40), 2, 3, 1, 1, "b".repeat(64))

    @Test fun gatesAtExactLimitsAndFailsClosedOnUnmeasuredLinesAndAreas() {
        val config = WorkflowChangeBudget.Config(2, 3, listOf("src"))
        assertEquals(4, WorkflowChangeBudget.reasons(config, measurement).size)
        assertEquals(1, WorkflowChangeBudget.reasons(config, null).size)
        assertTrue(WorkflowChangeBudget.reasons(WorkflowChangeBudget.disabled, null).isEmpty())
        assertTrue(WorkflowChangeBudget.reasons(WorkflowChangeBudget.Config(3, null, emptyList()), measurement).isEmpty())
        assertEquals(config, WorkflowChangeBudget.decode(WorkflowChangeBudget.encode(config)))
        assertFalse(WorkflowChangeBudget.valid(config.copy(protectedAreas = listOf("../outside"))))
        assertNull(WorkflowChangeBudget.decode("""{"files":"2","protected":[]}"""))
    }

    @Test fun strictBoundedMeasurementParser() {
        val raw = "CV_CHANGE_BUDGET_1 ${measurement.head} 2 3 1 1 ${measurement.fingerprint}"
        assertEquals(measurement, WorkflowChangeBudget.parse(raw))
        assertNull(WorkflowChangeBudget.parse(raw.replace("2 3 1 1", "2 3 4 1")))
        assertNull(WorkflowChangeBudget.parse(raw.replace("2 3 1 1", "-2 3 1 1")))
        assertNull(WorkflowChangeBudget.parse(raw + "\nextra"))
    }
}
