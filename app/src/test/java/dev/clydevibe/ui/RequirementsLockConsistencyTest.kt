package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class RequirementsLockConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "requirements.lock" }.associate { it.name to it.status }

    @Test fun comparesRequirementsTxtWithRequirementsLock() {
        put("requirements.txt", "distlib ==0.3.6\nfreezegun\npip >=26.0\nmissing==1.0.0\n")
        put(
            "requirements.lock",
            """
            # generated
            distlib==0.3.6 \
                --hash=sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
                # via requirements.txt
            freezegun==1.5.1
            pip==26.0
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "distlib" to LockfileConsistencyCheck.Status.MATCH,
                "freezegun" to LockfileConsistencyCheck.Status.UNCHECKED,
                "pip" to LockfileConsistencyCheck.Status.UNCHECKED,
                "missing" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.startsWith("requirements.lock:") && it.contains("No pip or uv command was executed") })
    }

    @Test fun requirementsInProjectsStayOnPipTools() {
        put("requirements.in", "distlib==0.3.6\n")
        put("requirements.txt", "distlib==0.3.6\n")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, report.rows.single { it.name == "distlib" }.status)
        assertEquals("pip-tools", report.rows.single().ecosystem)

        put("requirements.lock", "distlib==0.3.6\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("requirements.lock: comparison unavailable") })
    }

    @Test fun failsClosedWhenLockIsLinkedOrManifestMissing() {
        put("requirements.lock", "distlib==0.3.6\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("requirements.lock: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("requirements.txt", "distlib==0.3.6\n")
        put("real.lock", "distlib==0.3.6\n")
        Files.createSymbolicLink(File(temp.root, "requirements.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("requirements.lock: comparison unavailable") })
    }
}
