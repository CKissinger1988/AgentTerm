package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class VendirLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "vendir" }.associate { it.name to it.status }

    @Test fun comparesGitShasAndHelmVersions() {
        put(
            "vendir.yml",
            """
            directories:
            - path: vendor
              contents:
              - path: match
                git:
                  url: https://github.com/example/match
                  ref: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
              - path: diff
                git:
                  url: https://github.com/example/diff
                  ref: bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
              - path: tag
                git:
                  url: https://github.com/example/tag
                  ref: v1.0.0
              - path: missing
                git:
                  url: https://github.com/example/missing
                  ref: cccccccccccccccccccccccccccccccccccccccc
              - path: chart
                helmChart:
                  name: contour
                  version: "7.10.1"
                  repository:
                    url: https://charts.example.invalid
              - path: image
                image:
                  url: example.invalid/app:latest
            """.trimIndent() + "\n",
        )
        put(
            "vendir.lock.yml",
            """
            directories:
            - contents:
              - git:
                  sha: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
                path: match
              - git:
                  sha: dddddddddddddddddddddddddddddddddddddddd
                path: diff
              - git:
                  sha: eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee
                  tags:
                  - v1.0.0
                path: tag
              - helmChart:
                  version: 7.10.1
                path: chart
              - image:
                  url: example.invalid/app@sha256:fff
                path: image
              - git:
                  sha: ffffffffffffffffffffffffffffffffffffffff
                path: lockonly
              path: vendor
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["vendor/match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["vendor/diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["vendor/tag"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["vendor/missing"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["vendor/chart"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["vendor/image"])
        assertFalse(statuses.containsKey("vendor/lockonly"))
        assertTrue(report.notes.any { it.contains("No vendir command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun bothNamesTemplatesAndSymlinksFailClosed() {
        put("vendir.yml", "directories:\n- path: vendor\n  contents:\n  - path: app\n    git:\n      ref: main\n")
        put("vendir.yaml", "directories: []\n")
        put("vendir.lock.yml", "directories:\n- contents:\n  - git:\n      sha: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\n    path: app\n  path: vendor\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("vendir: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("vendir.yml", "directories:\n- path: vendor\n  contents:\n  - path: app\n    git:\n      ref: {{ .sha }}\n")
        put("vendir.lock.yml", "directories:\n- contents:\n  - git:\n      sha: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\n    path: app\n  path: vendor\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("vendir.yml", "directories:\n- path: vendor\n  contents:\n  - path: app\n    git:\n      ref: main\n")
        put("real.lock", "directories: []\n")
        Files.createSymbolicLink(File(temp.root, "vendir.lock.yml").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
