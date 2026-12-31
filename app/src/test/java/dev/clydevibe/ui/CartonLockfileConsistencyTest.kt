package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CartonLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "carton" }.associate { it.name to it.status }

    private fun lock(provides: String) =
        """{"version":"0.9","modules":{"Match-Pkg":{"name":"Match-Pkg","provides":{$provides}}}}"""

    @Test fun comparesExactPinsAndLeavesUnversionedProvidesUnchecked() {
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\nrequires 'Diff::Pkg', '== 2.0.0';\nrequires 'Null::Pkg', '== 1.0';\nrequires 'Bare::Pkg';\nrequires 'Missing::Pkg', '== 3.0.0';\n")
        put(
            "carton.lock",
            lock(
                """
                "Match::Pkg":{"version":"1.2.3"},
                "Diff::Pkg":{"version":"9.9.9"},
                "Null::Pkg":{"version":null},
                "Bare::Pkg":{"version":"1.0"}
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "Match::Pkg" to LockfileConsistencyCheck.Status.MATCH,
                "Diff::Pkg" to LockfileConsistencyCheck.Status.DIFFERENT,
                "Null::Pkg" to LockfileConsistencyCheck.Status.UNCHECKED,
                "Bare::Pkg" to LockfileConsistencyCheck.Status.UNCHECKED,
                "Missing::Pkg" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.startsWith("carton:") && it.contains("No carton command was executed") })
    }

    @Test fun snapshotProjectsStayOnTheSnapshotCheck() {
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\n")
        put(
            "cpanfile.snapshot",
            "# carton snapshot format: version 1.0\nDISTRIBUTIONS\n  Demo-Dist-1.0\n    pathname: D/DE/DEMO/Demo-Dist-1.0.tar.gz\n    provides:\n      Match::Pkg 1.2.3\n    requirements:\n      perl 0\n",
        )
        assertEquals(LockfileConsistencyCheck.Status.MATCH, LockfileConsistencyCheck.inspectAll(temp.root).rows.single { it.name == "Match::Pkg" }.status)
    }

    @Test fun failsClosedWhenBothLocksOrCartonLockIsLinked() {
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\n")
        put(
            "cpanfile.snapshot",
            "# carton snapshot format: version 1.0\nDISTRIBUTIONS\n  Demo-Dist-1.0\n    pathname: D/DE/DEMO/Demo-Dist-1.0.tar.gz\n    provides:\n      Match::Pkg 1.2.3\n    requirements:\n      perl 0\n",
        )
        put("carton.lock", lock(""""Match::Pkg":{"version":"1.2.3"}"""))
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("cpanfile: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\n")
        put("real.lock", lock(""""Match::Pkg":{"version":"1.2.3"}"""))
        Files.createSymbolicLink(File(temp.root, "carton.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("carton: comparison unavailable") })
    }
}
