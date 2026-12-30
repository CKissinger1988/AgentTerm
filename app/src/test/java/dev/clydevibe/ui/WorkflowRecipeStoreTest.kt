package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class WorkflowRecipeStoreTest {
    private val id = "11111111-2222-3333-4444-555555555555"

    @Test fun roundTripsValidatedRecipesAndTriggers() {
        val schedule = WorkflowReviewTrigger.schedule(5_000, 10)!!
        val recipe = WorkflowRecipe.validate(id, "Release check", listOf("build", "test"), true)!!.copy(trigger = schedule)
        val decoded = WorkflowRecipeStore.decode(WorkflowRecipeStore.encode(listOf(recipe)))
        assertEquals(listOf(recipe), decoded)
    }

    @Test fun rejectsMalformedEntriesWithoutFailingValidRecipes() {
        val valid = WorkflowRecipe.validate(id, "Build", listOf("build"))!!
        val raw = WorkflowRecipeStore.encode(listOf(valid))
        assertTrue(WorkflowRecipeStore.decode("not json").isEmpty())
        val tampered = raw.replace("\"build\"", "\"shell\"")
        assertTrue(WorkflowRecipeStore.decode(tampered).isEmpty())
        val duplicate = WorkflowRecipeStore.decode(WorkflowRecipeStore.encode(listOf(valid, valid.copy(name = "Other"))))
        assertEquals(1, duplicate.size)
    }
}
