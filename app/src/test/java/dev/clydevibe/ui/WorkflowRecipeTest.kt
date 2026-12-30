package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class WorkflowRecipeTest {
    private val id = "12345678-1234-1234-1234-123456789abc"

    @Test fun boundedValidatedRecipesCannotContainCommands() {
        val steps = mutableListOf("build", "test")
        val recipe = WorkflowRecipe.validate(id, "  Verify  ", steps)!!
        steps.clear()
        assertEquals("Verify", recipe.name)
        assertEquals(listOf("build", "test"), recipe.steps)
        assertNull(WorkflowRecipe.validate("x".repeat(36), "Test", listOf("test")))
        assertNull(WorkflowRecipe.validate(id, "", listOf("test")))
        assertNull(WorkflowRecipe.validate(id, "x".repeat(49), listOf("test")))
        assertNull(WorkflowRecipe.validate(id, "Unsafe\nname", listOf("test")))
        assertNull(WorkflowRecipe.validate(id, "Test", emptyList()))
        assertNull(WorkflowRecipe.validate(id, "Test", List(7) { "test" }))
        assertNull(WorkflowRecipe.validate(id, "Test", listOf("test; echo hi")))
    }

    @Test fun approvalGateIsOptInAndAppliesOnlyAfterFirstStep() {
        val defaultRecipe = WorkflowRecipe.validate(id, "Verify", listOf("build", "test"))!!
        assertFalse(WorkflowRecipe.Cursor(id, defaultRecipe).next(0, null, false)!!.requiresApproval)
        val gated = WorkflowRecipe.validate(id, "Review", listOf("build", "test", "bundle"), true)!!
        val first = WorkflowRecipe.Cursor(id, gated)
        assertFalse(first.requiresApproval)
        assertNull(first.next(1, null, false))
        assertNull(first.next(0, null, true))
        val second = first.next(0, null, false)!!
        assertTrue(second.requiresApproval)
        assertTrue(second.next(0, null, false)!!.requiresApproval)
    }

    @Test fun runStepsInOrderOnlyOnConfirmedSuccess() {
        val recipe = WorkflowRecipe.validate(id, "Verify", listOf("build", "test", "bundle"))!!
        val start = WorkflowRecipe.Cursor(id, recipe)
        assertEquals("build", start.task)
        assertTrue(start.display.contains("1/3"))
        assertNull(start.next(1, null, false))
        assertNull(start.next(null, null, false))
        assertNull(start.next(0, "Cancelled", false))
        assertNull(start.next(0, null, true))
        val second = start.next(0, null, false)!!
        assertEquals(id, second.runId)
        assertEquals("test", second.task)
        assertTrue(second.display.contains("2/3"))
        val last = second.next(0, null, false)!!
        assertEquals("bundle", last.task)
        assertNull(last.next(0, null, false))
    }
}
