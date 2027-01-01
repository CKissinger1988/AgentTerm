package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class HelmfileLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "helmfile" }.associate { it.name to it.status }

    @Test fun comparesExactHelmfilePins() {
        put(
            "helmfile.yaml",
            """
            repositories:
            - name: charts
              url: https://charts.example.invalid/
            releases:
              - name: match
                chart: charts/match
                version: 1.2.3
              - name: diff
                chart: charts/diff
                version: 1.0.0
              - name: range
                chart: charts/range
                version: ~2.0.0
              - name: missing
                chart: charts/missing
                version: 3.0.0
              - name: local
                chart: ./local
                version: 0.1.0
              - name: floating
                chart: charts/floating
            """.trimIndent() + "\n",
        )
        put(
            "helmfile.lock",
            """
            version: v1.0.0
            dependencies:
            - name: match
              repository: https://charts.example.invalid
              version: v1.2.3
            - name: diff
              repository: https://charts.example.invalid
              version: 1.0.1
            - name: range
              repository: https://charts.example.invalid
              version: 2.1.0
            - name: floating
              repository: https://charts.example.invalid
              version: 4.0.0
            - name: lockonly
              repository: https://charts.example.invalid
              version: 9.9.9
            digest: sha256:abc
            generated: "2026-01-01T00:00:00Z"
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["local"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["floating"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No helmfile or helm command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun comparesChartNameWhenReleaseNameDiffers() {
        put(
            "helmfile.yaml",
            """
            repositories:
            - name: hephy
              url: https://charts.teamhephy.com/
            releases:
              - name: hephy-workflow
                chart: hephy/workflow
                version: 2.23.0
            """.trimIndent() + "\n",
        )
        put(
            "helmfile.lock",
            """
            dependencies:
            - name: workflow
              repository: https://charts.teamhephy.com/
              version: v2.23.0
            """.trimIndent() + "\n",
        )
        assertEquals(
            LockfileConsistencyCheck.Status.MATCH,
            statuses(LockfileConsistencyCheck.inspectAll(temp.root))["hephy-workflow"],
        )
    }

    @Test fun nestedReleaseFieldsAndDuplicateLocks() {
        put(
            "helmfile.yml",
            """
            repositories:
              - name: charts
                url: https://charts.example.invalid
            releases:
              - name: app
                chart: charts/app
                version: v2.0.0
                values:
                  - chart: ignored
                    version: 9.9.9
            """.trimIndent() + "\n",
        )
        put(
            "helmfile.lock",
            """
            dependencies:
            - name: app
              repository: https://charts.example.invalid/
              version: 2.0.0
            - name: app
              repository: https://charts.example.invalid
              version: v2.0.0
            """.trimIndent() + "\n",
        )
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["app"])
    }

    @Test fun includesTemplatesAndMalformedLocksFailClosed() {
        put("helmfile.yaml", "helmfiles:\n- path: other.yaml\nreleases:\n- name: app\n  chart: charts/app\n  version: 1.0.0\n")
        put("helmfile.lock", "dependencies:\n- name: app\n  repository: https://charts.example.invalid\n  version: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("helmfile: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put(
            "helmfile.yaml",
            "repositories:\n- name: charts\n  url: https://charts.example.invalid\nreleases:\n- name: app\n  chart: charts/app\n  version: {{ .Values.version }}\n",
        )
        put("helmfile.lock", "dependencies:\n- name: app\n  repository: https://charts.example.invalid\n  version: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("helmfile.yaml", "repositories:\n- name: charts\n  url: https://charts.example.invalid\nreleases:\n- name: app\n  chart: charts/app\n  version: 1.0.0\n")
        put("helmfile.yml", "releases: []\n")
        put("helmfile.lock", "dependencies:\n- name: app\n  repository: https://charts.example.invalid\n  version: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("helmfile.yaml", "repositories:\n- name: charts\n  url: https://charts.example.invalid\nreleases:\n- name: app\n  chart: charts/app\n  version: 1.0.0\n")
        put("real.lock", "dependencies:\n- name: app\n  repository: https://charts.example.invalid\n  version: 1.0.0\n")
        Files.createSymbolicLink(File(temp.root, "helmfile.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
