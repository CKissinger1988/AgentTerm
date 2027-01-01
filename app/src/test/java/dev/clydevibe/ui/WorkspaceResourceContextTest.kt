package dev.clydevibe.ui

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceResourceContextTest {
    @Test fun cpuPressureIsMeasuredOrUnavailableNotInferred() {
        assertEquals(1.25, WorkspaceResourceContext.parseCpuPressure(
            "some avg10=1.25 avg60=1.00 avg300=0.10 total=1234\nfull avg10=0.00 total=0")!!, 0.001)
        for (value in listOf("", "full avg10=5.0", "some avg10=101.0", "some avg10=-1.0",
            "some avg10=NaN", "some avg10=1.0 avg10=2.0", "some avg10=1\nsome avg10=2", "x".repeat(513))) {
            assertNull(WorkspaceResourceContext.parseCpuPressure(value))
        }
    }

    @Test fun exactNullableResourceValuesRoundTripAndInvalidReportsFailClosed() {
        val sample = WorkspaceResourceContext.Sample(100, 0, 1000, 200, 1000, true, 0.0)
        assertEquals(sample, WorkspaceResourceContext.decode(WorkspaceResourceContext.encode(sample)))
        val unknown = WorkspaceResourceContext.Sample(100, null, null, null, null, null, null)
        assertEquals(unknown, WorkspaceResourceContext.decode(WorkspaceResourceContext.encode(unknown)))
        assertNull(WorkspaceResourceContext.decode(JSONObject("""{"at":100,"storageAvailable":101,"storageTotal":100}""")))
        assertNull(WorkspaceResourceContext.decode(JSONObject("""{"at":100,"memoryAvailable":"12","memoryTotal":100}""")))
        assertNull(WorkspaceResourceContext.decode(JSONObject("""{"at":100,"lowMemory":true}""")))
        assertNull(WorkspaceResourceContext.decode(JSONObject("""{"at":100,"cpuPressure10":101}""")))
        assertTrue(WorkspaceResourceContext.report(null, unknown).contains("No retained resource measurement"))
        assertTrue(WorkspaceResourceContext.report(sample, unknown).contains("do not measure peak usage"))
    }
}
