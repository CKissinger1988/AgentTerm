package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SpagoLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "spago" }.associate { "${it.section}:${it.name}" to it.status }

    @Test fun comparesRegistryAndExtraPinsAndLeavesRangesUnchecked() {
        put(
            "spago.yaml",
            """
            package:
              name: demo
              dependencies:
                - prelude: ">=6.0.0 <7.0.0"
                - missing
              test:
                dependencies:
                  - spec
            workspace:
              packageSet:
                registry: 81.4.0
              extraPackages:
                pinned: 4.0.0
                commitpkg:
                  git: https://github.com/example/commitpkg.git
                  ref: 0123456789abcdef0123456789abcdef01234567
                tagpkg:
                  git: https://github.com/example/tagpkg
                  ref: v1.2.3
            """.trimIndent() + "\n",
        )
        put(
            "spago.lock",
            """
            {
              "workspace": {
                "packages": { "demo": { "path": "./", "core": { "dependencies": [] }, "test": { "dependencies": [] } } },
                "package_set": { "address": { "registry": "81.4.0" } },
                "extra_packages": {
                  "pinned": "4.0.0",
                  "commitpkg": { "git": "https://github.com/example/commitpkg.git", "ref": "0123456789abcdef0123456789abcdef01234567" },
                  "tagpkg": { "git": "https://github.com/example/tagpkg", "ref": "v1.2.3" }
                }
              },
              "packages": {
                "prelude": { "type": "registry", "version": "6.0.2" },
                "spec": { "type": "registry", "version": "7.5.5" },
                "pinned": { "type": "registry", "version": "4.0.0" },
                "commitpkg": { "type": "git", "rev": "0123456789abcdef0123456789abcdef01234567" },
                "tagpkg": { "type": "git", "rev": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val rows = rows(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, rows["package-set:registry"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, rows["dependencies:prelude"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, rows["dependencies:missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, rows["test:spec"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, rows["extra:pinned"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, rows["extra:commitpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, rows["extra:tagpkg"])
        assertTrue(report.notes.any { it.contains("No spago command was executed") })
    }

    @Test fun yamlLocksAndLinkedFilesFailClosed() {
        put("spago.yaml", "package:\n  name: demo\n  dependencies:\n    - prelude\n")
        put("spago.lock", "workspace:\n  packages: {}\n")
        assertTrue(rows(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("spago: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("spago.yaml", "package:\n  name: demo\n  dependencies:\n    - prelude\n")
        put("real.lock", """{"workspace":{"packages":{"demo":{"path":"./","core":{"dependencies":[]},"test":{"dependencies":[]}}}},"packages":{"prelude":{"type":"registry","version":"6.0.2"}}}""")
        Files.createSymbolicLink(File(temp.root, "spago.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(rows(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
