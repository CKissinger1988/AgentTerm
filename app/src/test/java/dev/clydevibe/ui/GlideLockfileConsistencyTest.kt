package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GlideLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "glide" }.associate { "${it.section}:${it.name}" to it.status }

    @Test fun comparesCommitPinsAndLeavesRangesUnchecked() {
        put(
            "glide.yaml",
            """
            package: github.com/example/app
            import:
            - package: github.com/codegangsta/cli
              version: cfb38830724cc34fedffe9a2a29fb54fa9169cd1
            - package: github.com/Masterminds/semver
              version: ^1.4.0
            - package: gopkg.in/yaml.v2
              subpackages:
              - foo
            - package: github.com/missing/pkg
            testImport:
            - package: github.com/stretchr/testify
              version: master
            """.trimIndent() + "\n",
        )
        put(
            "glide.lock",
            """
            hash: b9e4643253d2170374b095ae0f19f71c3ef5c0549ba32a7148a6797e99a95144
            updated: 2019-07-09T18:35:06.713855-04:00
            imports:
            - name: github.com/codegangsta/cli
              version: cfb38830724cc34fedffe9a2a29fb54fa9169cd1
            - name: github.com/Masterminds/semver
              version: c7af12943936e8c39859482e61f0574c2fd7fc75
            - name: gopkg.in/yaml.v2
              version: 670d4cfef0544295bc27a114dbac37980d83185a
            - name: github.com/transitive/only
              version: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
            testImports:
            - name: github.com/stretchr/testify
              version: 34c6fa2dc70986bccbbffcc6130f6920a924b075
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "import:github.com/codegangsta/cli" to LockfileConsistencyCheck.Status.MATCH,
                "import:github.com/Masterminds/semver" to LockfileConsistencyCheck.Status.UNCHECKED,
                "import:gopkg.in/yaml.v2" to LockfileConsistencyCheck.Status.UNCHECKED,
                "import:github.com/missing/pkg" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
                "testImport:github.com/stretchr/testify" to LockfileConsistencyCheck.Status.UNCHECKED,
            ),
            rows(report),
        )
        assertFalse(report.rows.any { it.name.contains("transitive") })
        assertTrue(report.notes.any { it.contains("No glide command was executed") })
    }

    @Test fun reportsDifferentCommit() {
        put("glide.yaml", "import:\n- package: github.com/acme/lib\n  version: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\n")
        put("glide.lock", "imports:\n- name: github.com/acme/lib\n  version: bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\ntestImports: []\n")
        assertEquals(
            LockfileConsistencyCheck.Status.DIFFERENT,
            rows(LockfileConsistencyCheck.inspectAll(temp.root))["import:github.com/acme/lib"],
        )
    }

    @Test fun failsClosedOnLinkedLock() {
        put("glide.yaml", "import:\n- package: github.com/acme/lib\n")
        put("glide.lock", "imports:\n- name: github.com/acme/lib\n  version: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\n")
        Files.delete(File(temp.root, "glide.lock").toPath())
        Files.createSymbolicLink(File(temp.root, "glide.lock").toPath(), File(temp.root, "missing.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("glide: comparison unavailable") })
    }
}
