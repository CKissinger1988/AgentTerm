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
}
