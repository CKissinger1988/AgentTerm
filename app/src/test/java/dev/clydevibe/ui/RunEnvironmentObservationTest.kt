package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class RunEnvironmentObservationTest {
    private val output = """CV_TOOL_VERSIONS_1 {"python":"3.12.1","git":"2.43.0","node":null,"go":null,"cargo":null,"rustc":null,"java":null}"""

    @Test fun roundTripsOnlyBoundedVersions() {
        val sample = RunEnvironmentObservation.parse(output, 100)!!
        assertEquals("3.12.1", sample.versions["python"])
        assertNull(sample.versions["node"])
        assertEquals(sample, RunEnvironmentObservation.decode(RunEnvironmentObservation.encode(sample)))
    }

    @Test fun rejectsUnexpectedFieldsTextAndTimes() {
        assertNull(RunEnvironmentObservation.parse(output.replace("3.12.1", "secret"), 100))
        assertNull(RunEnvironmentObservation.parse(output + "\nextra", 100))
        assertNull(RunEnvironmentObservation.parse(output.replace("\"node\":null", "\"other\":null"), 100))
        assertNull(RunEnvironmentObservation.parse(output, 0))
    }

    @Test fun comparisonsDistinguishUnknownFromChanged() {
        val before = RunEnvironmentObservation.parse(output, 100)!!
        val after = RunEnvironmentObservation.parse(output.replace("2.43.0", "2.44.0"), 200)!!
        val report = RunEnvironmentObservation.compare(before, after)
        assertTrue(report.contains("2.43.0 → 2.44.0"))
        assertTrue(report.contains("Unknown on one or both"))
        assertTrue(report.contains("Same (3.12.1)"))
    }

    @Test fun declaredTargetSurvivesStorage() {
        val sample = RunEnvironmentObservation.parse(output, 100)!!.copy(target = RunEnvironmentObservation.Target.ANDROID_DEBUG)
        assertEquals(sample, RunEnvironmentObservation.decode(RunEnvironmentObservation.encode(sample)))
        assertTrue(RunEnvironmentObservation.describe(sample).contains("android_debug"))
    }

    @Test fun missingRequiredToolsRemainUnknown() {
        val legacy = RunEnvironmentObservation.parse(output, 100)!!
        assertEquals(setOf("git"), RunEnvironmentObservation.missingRequired(setOf("git"), legacy))
        val versions = output.substringAfter(" ")
        val path = """{"python":true,"git":true,"node":false,"go":null,"cargo":null,"rustc":null,"java":null}"""
        val sample = RunEnvironmentObservation.parse("""CV_TOOL_VERSIONS_2 {"versions":$versions,"path":$path}""", 100)!!
        assertEquals(setOf("node"), RunEnvironmentObservation.missingRequired(setOf("git", "node"), sample))
        assertEquals(setOf("git", "node"), RunEnvironmentObservation.missingRequired(setOf("git", "node"), null))
        assertEquals(sample, RunEnvironmentObservation.decode(RunEnvironmentObservation.encode(sample)))
    }
}
