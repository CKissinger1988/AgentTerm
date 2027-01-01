package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ObservedBuildSettingsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun onlyTypedAllowlistedDeclarationsSurvive() {
        val root = temporary.root.canonicalFile
        File(root, "gradle.properties").writeText("""
            android.useAndroidX=true
            android.nonTransitiveRClass=false
            org.gradle.workers.max=12
            org.gradle.parallel=true
            kotlin.code.style=official
            org.gradle.configuration-cache=secret-value
            signingPassword=secret-value
            org.gradle.jvmargs=-Dpassword=secret-value
        """.trimIndent())
        val sample = ObservedBuildSettings.inspect(root)
        assertEquals(ObservedBuildSettings.State.PRESENT, sample.state)
        assertEquals("12", sample.values["org.gradle.workers.max"])
        assertEquals("true", sample.values["android.useAndroidX"])
        assertFalse(sample.values.containsKey("org.gradle.configuration-cache"))
        assertFalse(ObservedBuildSettings.encode(sample).toString().contains("secret-value"))
        assertEquals(sample, ObservedBuildSettings.decode(ObservedBuildSettings.encode(sample)))
        val run = RunEnvironmentObservation.Sample(100, RunEnvironmentObservation.tools.associateWith { null },
            buildSettings = sample)
        assertEquals(run, RunEnvironmentObservation.decode(RunEnvironmentObservation.encode(run)))
    }

    @Test fun comparisonDistinguishesChangedAndUnavailableDeclarations() {
        val root = temporary.root.canonicalFile
        val absent = ObservedBuildSettings.inspect(root)
        assertEquals(ObservedBuildSettings.State.ABSENT, absent.state)
        val file = File(root, "gradle.properties")
        file.writeText("org.gradle.workers.max=2\n")
        val before = ObservedBuildSettings.inspect(root)
        file.writeText("org.gradle.workers.max=8\n")
        val after = ObservedBuildSettings.inspect(root)
        assertTrue(ObservedBuildSettings.compare(before, after).contains("2 → 8"))
        file.writeText("org.gradle.workers.max=999999\n")
        assertFalse(ObservedBuildSettings.inspect(root).values.containsKey("org.gradle.workers.max"))
        file.delete()
        Files.createSymbolicLink(file.toPath(), File(root, "other").toPath())
        assertEquals(ObservedBuildSettings.State.UNAVAILABLE, ObservedBuildSettings.inspect(root).state)
    }
}
