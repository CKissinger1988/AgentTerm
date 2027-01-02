package dev.clydevibe.ui

import dev.clydevibe.term.BuildEnvironmentSnapshot
import org.junit.Assert.*
import org.junit.Test

class IdeBuildEnvironmentSnapshotTest {
    private val id = "c34a1f36-832a-4f9e-8b3e-104f90c2710a"
    private fun sample() = RunEnvironmentObservation.Sample(123,
        RunEnvironmentObservation.tools.associateWith { if (it == "java") "17.0.1" else "1.2.3" },
        RunEnvironmentObservation.Target.ANDROID_DEBUG)

    @Test fun preservesObservedVersionsAndDeclaresUnknownFields() {
        val snapshot = IdeBuildEnvironmentSnapshot.from(id, 100, sample())!!
        assertEquals("17.0.1", snapshot.tools["java"])
        assertEquals("1.2.3", snapshot.tools["python3"])
        assertNull(snapshot.tools["gradle"])
        assertNull(snapshot.tools["adb"])
        assertTrue(snapshot.envPresent.values.all { it == null })
        assertEquals("android_debug", snapshot.target)
        assertEquals(BuildEnvironmentSnapshot.EvidenceTag.UNKNOWN, snapshot.evidence)
        assertEquals(snapshot, BuildEnvironmentSnapshot.decode(BuildEnvironmentSnapshot.encode(snapshot)))
    }

    @Test fun reviewIsExplicitAndComparisonRequiresSameRun() {
        val first = IdeBuildEnvironmentSnapshot.from(id, 100, sample(), ownerReviewed = true)!!
        assertEquals(BuildEnvironmentSnapshot.EvidenceTag.OWNER_REVIEWED, first.evidence)
        val later = IdeBuildEnvironmentSnapshot.from(id, 100, sample().copy(target = RunEnvironmentObservation.Target.WEB))!!
        assertTrue(IdeBuildEnvironmentSnapshot.compare(first, later)!!.contains("Declared target"))
        val other = IdeBuildEnvironmentSnapshot.from(id, 101, sample())!!
        assertNull(IdeBuildEnvironmentSnapshot.compare(first, other))
        assertNull(IdeBuildEnvironmentSnapshot.from(id, 100, null))
        assertNull(IdeBuildEnvironmentSnapshot.from("bad/id", 100, sample()))
    }
}
