package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class HelmLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Helm" }.associate { it.name to it.status }

    @Test fun comparesExactChartDependencies() {
        put(
            "Chart.yaml",
            """
            apiVersion: v2
            name: demo
            version: 0.1.0
            dependencies:
            - name: match-chart
              version: 1.2.3
              repository: https://charts.example.test
            - name: different-chart
              version: "2.0.0"
              repository: https://charts.example.test
            - name: missing-chart
              version: 3.0.0
              repository: https://charts.example.test
            - name: range-chart
              version: ^1.0.0
              repository: https://charts.example.test
            """.trimIndent(),
        )
        put(
            "Chart.lock",
            """
            dependencies:
            - name: match-chart
              repository: https://charts.example.test
              version: 1.2.3
            - name: different-chart
              repository: https://charts.example.test
              version: 9.9.9
            - name: range-chart
              repository: https://charts.example.test
              version: 1.4.0
            - name: lock-only
              repository: https://charts.example.test
              version: 1.0.0
            digest: sha256:abc
            generated: "2026-01-01T00:00:00Z"
            """.trimIndent(),
        )
        val statuses = statuses(LockfileConsistencyCheck.inspectAll(temp.root))
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match-chart"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["different-chart"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing-chart"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range-chart"])
        assertFalse(statuses.containsKey("lock-only"))
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.contains("does not prove downloaded charts") })
    }

    @Test fun aliasIdentityAndComments() {
        put(
            "Chart.yaml",
            """
            name: demo # chart
            dependencies:
            - name: child
              alias: aliased # local name
              version: '1.0.0+build.1'
              repository: https://charts.example.test
              tags:
                - frontend
            """.trimIndent(),
        )
        put(
            "Chart.lock",
            """
            dependencies:
            - name: child
              repository: https://charts.example.test
              version: 1.0.0+build.1
            digest: sha256:def
            generated: "2026-01-01T00:00:00Z"
            """.trimIndent(),
        )
        assertEquals(
            LockfileConsistencyCheck.Status.MATCH,
            statuses(LockfileConsistencyCheck.inspectAll(temp.root))["aliased"],
        )
    }

    @Test fun duplicatesSymlinkAndMalformedFailClosed() {
        put(
            "Chart.yaml",
            """
            dependencies:
            - name: dup
              version: 1.0.0
            - name: dup
              version: 2.0.0
            """.trimIndent(),
        )
        put("Chart.lock", "dependencies:\n- name: dup\n  version: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        val chart = put("Chart.yaml", "dependencies:\n- name: linked\n  version: 1.0.0\n")
        put("real.lock", "dependencies:\n- name: linked\n  version: 1.0.0\n")
        Files.createSymbolicLink(File(temp.root, "Chart.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(chart.isFile)

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Chart.yaml", "dependencies:\n- name: broken\n  version: 1.0.0\n  mystery: yes\n")
        put("Chart.lock", "dependencies:\n- name: broken\n  version: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun missingChartAndAbsentLockStayQuiet() {
        put("Chart.lock", "dependencies:\n- name: child\n  version: 1.0.0\n")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "Helm" })
        assertTrue(missing.notes.any { it.contains("no Chart.yaml") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Chart.yaml", "dependencies:\n- name: child\n  version: 1.0.0\n")
        val absent = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(absent.rows.none { it.ecosystem == "Helm" })
    }
}
