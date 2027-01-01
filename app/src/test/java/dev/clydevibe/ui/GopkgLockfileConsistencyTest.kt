package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GopkgLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "dep" }.associate { it.name to it.status }

    @Test fun comparesExactPinsAndLeavesRangesUnchecked() {
        put(
            "Gopkg.toml",
            """
            [[constraint]]
              name = "github.com/opencontainers/runtime-spec"
              version = "=v1.0.1"
            [[constraint]]
              name = "github.com/pkg/errors"
              version = "^0.8.0"
            [[constraint]]
              name = "github.com/docker/distribution"
              branch = "master"
            [[override]]
              name = "github.com/sirupsen/logrus"
              revision = "3e01752db0189b9157070a0e1668a620f9a85da2"
            [[constraint]]
              name = "github.com/missing/project"
              version = "=1.0.0"
            """.trimIndent() + "\n",
        )
        put(
            "Gopkg.lock",
            """
            [[projects]]
              name = "github.com/opencontainers/runtime-spec"
              packages = ["specs-go"]
              revision = "4e3b9264a330d094b0386c3703c5f379119711e8"
              version = "v1.0.1"

            [[projects]]
              name = "github.com/pkg/errors"
              packages = ["."]
              revision = "645ef00459ed84a119197bfb8d8205042c6df63d"
              version = "v0.8.0"

            [[projects]]
              branch = "master"
              name = "github.com/docker/distribution"
              packages = [
                ".",
                "reference",
              ]
              revision = "16128bbac47f75050e82f7e91b04df33775e0c23"

            [[projects]]
              name = "github.com/Sirupsen/logrus"
              packages = ["."]
              revision = "3e01752db0189b9157070a0e1668a620f9a85da2"
              version = "v1.0.6"

            [[projects]]
              name = "github.com/transitive/only"
              packages = ["."]
              revision = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
              version = "v1.0.0"

            [solve-meta]
              analyzer-name = "dep"
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "github.com/opencontainers/runtime-spec" to LockfileConsistencyCheck.Status.MATCH,
                "github.com/pkg/errors" to LockfileConsistencyCheck.Status.UNCHECKED,
                "github.com/docker/distribution" to LockfileConsistencyCheck.Status.UNCHECKED,
                "github.com/sirupsen/logrus" to LockfileConsistencyCheck.Status.MATCH,
                "github.com/missing/project" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertFalse(report.rows.any { it.name.contains("transitive") })
        assertTrue(report.notes.any { it.contains("No dep command was executed") })
    }

    @Test fun reportsDifferentExactVersion() {
        put("Gopkg.toml", "[[dependencies]]\nname = \"github.com/acme/lib\"\nversion = \"=1.2.3\"\n")
        put(
            "Gopkg.lock",
            "[[projects]]\nname = \"github.com/acme/lib\"\npackages = [\".\"]\nrevision = \"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\"\nversion = \"v1.2.4\"\n",
        )
        assertEquals(
            LockfileConsistencyCheck.Status.DIFFERENT,
            rows(LockfileConsistencyCheck.inspectAll(temp.root))["github.com/acme/lib"],
        )
    }

    @Test fun failsClosedOnDuplicateAndLinkedLock() {
        put(
            "Gopkg.toml",
            "[[constraint]]\nname = \"github.com/acme/lib\"\nversion = \"=1.0.0\"\n[[override]]\nname = \"github.com/acme/lib\"\nversion = \"=1.0.0\"\n",
        )
        put(
            "Gopkg.lock",
            "[[projects]]\nname = \"github.com/acme/lib\"\npackages = [\".\"]\nrevision = \"cccccccccccccccccccccccccccccccccccccccc\"\nversion = \"v1.0.0\"\n",
        )
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("dep: comparison unavailable") })
        File(temp.root, "Gopkg.toml").writeText("[[constraint]]\nname = \"github.com/acme/lib\"\nversion = \"=1.0.0\"\n")
        Files.delete(File(temp.root, "Gopkg.lock").toPath())
        Files.createSymbolicLink(File(temp.root, "Gopkg.lock").toPath(), File(temp.root, "missing.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("dep: comparison unavailable") })
    }
}
