package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class AlireLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "alire" }.associate { it.name to it.status }

    @Test fun comparesExactPinsAndLeavesConstraintsUnchecked() {
        put(
            "alire.toml",
            """
            name = "demo"
            [[depends-on]]
            match = "1.2.3"
            diff = "1.0.0"
            caret = "^1.2.0"
            tilde = "~1.2.0"
            missing = "0.1.0"
            """.trimIndent() + "\n",
        )
        put(
            "alire.lock",
            """
            [solution]
            [solution.context]
            solved = true
            [[solution.state]]
            crate = "match"
            fulfilment = "solved"
            [solution.state.release]
            version = "1.2.3"
            [[solution.state]]
            crate = "diff"
            fulfilment = "solved"
            [solution.state.release]
            version = "1.0.1"
            [[solution.state]]
            crate = "caret"
            fulfilment = "solved"
            [solution.state.release]
            version = "1.4.0"
            [[solution.state]]
            crate = "tilde"
            fulfilment = "solved"
            [solution.state.release]
            version = "1.2.4"
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["caret"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["tilde"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertTrue(report.notes.any { it.contains("No alr command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun multilineDescriptionOutsideDependenciesIsAccepted() {
        put(
            "alire.toml",
            "long-description = \"\"\"first\nsecond\n\"\"\"\n[[depends-on]]\nmatch = \"1.0.0\"\n",
        )
        put("alire.lock", "[[solution.state]]\ncrate = \"match\"\n[solution.state.release]\nversion = \"1.0.0\"\n")
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["match"])
    }

    @Test fun conditionalAndMalformedLocksFailClosed() {
        put("alire.toml", "[depends-on.\"case(os)\".linux]\nmatch = \"1.0.0\"\n")
        put("alire.lock", "[[solution.state]]\ncrate = \"match\"\n[solution.state.release]\nversion = \"1.0.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("alire: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("alire.toml", "[[depends-on]]\nmatch = \"1.0.0\"\n")
        put("real.lock", "[[solution.state]]\ncrate = \"match\"\n[solution.state.release]\nversion = \"1.0.0\"\n")
        Files.createSymbolicLink(File(temp.root, "alire.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
