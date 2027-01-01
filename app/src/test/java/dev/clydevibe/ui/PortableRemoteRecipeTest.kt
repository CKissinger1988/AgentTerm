package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class PortableRemoteRecipeTest {
    private val profile = RemoteSshProfile("example.org", "builder", 22, "/work")
    private val other = RemoteSshProfile("other.example.org", "developer", 2222, "/project")
    private val recipe = PortableRemoteRecipe.Recipe("Checks", listOf("make build", "make test"))
    private val password = "a strong unique test passphrase".toCharArray()

    @Test fun roundTripAcrossProfilesAndRejectWrongPassword() {
        val envelope = PortableRemoteRecipe.seal(recipe, profile, password)!!
        assertFalse(envelope.contains("make build"))
        assertFalse(envelope.contains("example.org"))
        assertEquals(recipe, PortableRemoteRecipe.open(envelope, other, password))
        assertNull(PortableRemoteRecipe.open(envelope, other, "incorrect password here".toCharArray()))
        val position = envelope.indexOf('.') + 20
        val replacement = if (envelope[position] == 'A') 'B' else 'A'
        val tampered = envelope.replaceRange(position, position + 1, replacement.toString())
        assertNull(PortableRemoteRecipe.open(tampered, other, password))
    }

    @Test fun rejectsInvalidAndOversizedInput() {
        assertNull(PortableRemoteRecipe.seal(recipe, profile, "short".toCharArray()))
        assertNull(PortableRemoteRecipe.seal(recipe.copy(commands = listOf("one")), profile, password))
        assertNull(PortableRemoteRecipe.open("X".repeat(PortableRemoteRecipe.MAX_TEXT + 1), profile, password))
        assertNull(PortableRemoteRecipe.open("CV_REMOTE_RECIPE_1.invalid!", profile, password))
    }
}
