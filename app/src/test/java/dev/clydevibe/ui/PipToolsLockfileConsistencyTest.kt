package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PipToolsLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "pip-tools" }.associate { it.name to it.status }

    @Test fun comparesExactRequirementsPins() {
        put(
            "requirements.in",
            """
            Match_Pkg==1.2.3
            diffpkg==2.0.0
            missingpkg==3.0.0
            rangepkg>=1.0
            barepkg
            markedpkg==4.0.0; python_version < "3.12"
            -e file:.[test]
            """.trimIndent() + "\n",
        )
        put(
            "requirements.txt",
            """
            #
            # pip-compile requirements.in
            #
            match-pkg==1.2.3 \
                --hash=sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa \
                --hash=sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb \
                # via -r requirements.in
            diffpkg==9.9.9
            rangepkg==1.4.0
            barepkg==0.1.0
            markedpkg==4.0.0
            lockonly==1.0.0
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match-pkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["markedpkg"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No pip, pip-compile, or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun malformedRequirementsFailClosed() {
        put("requirements.in", "pkg==1.0.0\n")
        put("requirements.txt", "pkg==1.0.0\n")
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["pkg"])

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("requirements.in", "-r other.in\npkg==1.0.0\n")
        put("requirements.txt", "pkg==1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("pip-tools: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("requirements.in", "pkg==1.0.0\npkg==1.0.0\n")
        put("requirements.txt", "pkg==1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("requirements.in", "pkg==1.0.0\n")
        put("requirements.txt", "pkg==1.0.0\npkg==2.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("requirements.in", "pkg==1.0.0\n")
        put("real.txt", "pkg==1.0.0\n")
        Files.createSymbolicLink(File(temp.root, "requirements.txt").toPath(), File(temp.root, "real.txt").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
