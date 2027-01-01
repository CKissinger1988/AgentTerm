package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class MixLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Mix" }.associate { it.name to it.status }

    private fun mixExs(vararg deps: String) = buildString {
        appendLine("defmodule Demo.MixProject do")
        appendLine("  use Mix.Project")
        appendLine("  defp deps do")
        appendLine("    [")
        deps.forEach { appendLine("      $it,") }
        appendLine("    ]")
        appendLine("  end")
        appendLine("end")
    }.trimEnd()

    private fun mixLock(vararg entries: String) = buildString {
        appendLine("%{")
        entries.forEach { appendLine("  $it,") }
        appendLine("}")
    }.trimEnd()

    private fun hexEntry(name: String, version: String) =
        """"$name": {:hex, :$name, "$version", "checksum", 0}"""

    private fun gitEntry(name: String) =
        """"$name": {:git, "https://example.com/$name.git", "abc123", []}"""

    @Test fun comparesExactDepsDeclarations() {
        put(
            "mix.exs",
            mixExs(
                """{:match_dep, "1.0.0"}""",
                """{:different_dep, "2.0.0"}""",
                """{:missing_dep, "3.0.0"}""",
                """{:range_dep, "~> 4.0"}""",
            ),
        )
        put(
            "mix.lock",
            mixLock(
                hexEntry("match_dep", "1.0.0"),
                hexEntry("different_dep", "2.1.0"),
                hexEntry("range_dep", "4.5.0"),
                hexEntry("lock_only", "9.0.0"),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["match_dep"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["different_dep"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["missing_dep"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["range_dep"])
        assertFalse(report.rows.any { it.name == "lock_only" })
        assertTrue(report.notes.any { it.contains("No mix, elixir or network command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun optionTupleIsUnchecked() {
        put(
            "mix.exs",
            mixExs(
                """{:match_dep, "1.0.0"}""",
                """{:opt_dep, "1.0.0", only: :dev}""",
            ),
        )
        put("mix.lock", mixLock(hexEntry("match_dep", "1.0.0"), hexEntry("opt_dep", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["match_dep"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["opt_dep"])
    }

    @Test fun symlinkedLockFailsClosed() {
        put("mix.exs", mixExs("""{:foo_dep, "1.0.0"}"""))
        val target = File(temp.root, "mix.lock.target")
        target.writeText(mixLock(hexEntry("foo_dep", "1.0.0")))
        Files.createSymbolicLink(File(temp.root, "mix.lock").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Mix: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Mix" })
    }

    @Test fun absentMixLockDoesNotRunCheck() {
        put("mix.exs", mixExs("""{:foo_dep, "1.0.0"}"""))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "Mix" })
        assertFalse(report.notes.any { it.startsWith("Mix:") })
    }

    @Test fun duplicateMixNamesFailClosed() {
        put(
            "mix.exs",
            mixExs(
                """{:dup_dep, "1.0.0"}""",
                """{:dup_dep, "2.0.0"}""",
            ),
        )
        put("mix.lock", mixLock(hexEntry("dup_dep", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Mix: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Mix" })
    }

    @Test fun mixOnlyProjectIsSupportedManifest() {
        put("mix.exs", mixExs("""{:foo_dep, "1.0.0"}"""))
        put("mix.lock", mixLock(hexEntry("foo_dep", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "Mix" })
    }

    @Test fun declaredHexMissingWhenLockIsGitOnly() {
        put("mix.exs", mixExs("""{:git_only, "1.0.0"}"""))
        put("mix.lock", mixLock(gitEntry("git_only")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses(report)["git_only"])
    }

    @Test fun eqPrefixExactVersionMatches() {
        put("mix.exs", mixExs("""{:eq_dep, "== 1.2.3"}"""))
        put("mix.lock", mixLock(hexEntry("eq_dep", "1.2.3")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["eq_dep"])
    }

    @Test fun missingMixExsReturnsNote() {
        put("mix.lock", mixLock(hexEntry("foo_dep", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it == "Mix: no mix.exs present." })
        assertTrue(report.rows.none { it.ecosystem == "Mix" })
    }

    @Test fun hexAtomMismatchFailsClosed() {
        put("mix.exs", mixExs("""{:foo_dep, "1.0.0"}"""))
        put("mix.lock", mixLock(""""foo_dep": {:hex, :other_dep, "1.0.0", "checksum", 0}"""))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Mix: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Mix" })
    }
}