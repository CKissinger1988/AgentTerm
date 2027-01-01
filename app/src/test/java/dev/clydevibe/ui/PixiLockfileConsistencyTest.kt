package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PixiLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "pixi" }.associate { it.name to it.status }

    @Test fun comparesExactPixiPins() {
        put(
            "pixi.toml",
            """
            [dependencies]
            matchpkg = "==1.2.3"
            diffpkg = "==2.0.0"
            missingpkg = "==3.0.0"
            rangepkg = ">=1.0"
            [feature.tools.dependencies]
            featurepkg = "==4.5.6"
            [package.build-dependencies."if(linux)"]
            clang = ">=22,<23"
            [pypi-dependencies]
            Match_Pip = "==9.9.9"
            barepip = "*"
            """.trimIndent() + "\n",
        )
        put(
            "pixi.lock",
            """
            version: 6
            environments:
              default:
                packages:
                  linux-64:
                  - conda: https://example.invalid/linux-64/matchpkg-1.2.3-0.conda
            packages:
            - conda: https://example.invalid/linux-64/matchpkg-1.2.3-0.conda
            - conda: https://example.invalid/linux-64/diffpkg-9.9.9-0.conda
            - conda: https://example.invalid/linux-64/rangepkg-1.1.0-0.conda
            - conda: https://example.invalid/linux-64/featurepkg-4.5.6-0.conda
            - conda: https://example.invalid/linux-64/clang-22.1.0-0.conda
            - conda: https://example.invalid/linux-64/lockonly-1.0.0-0.conda
            - pypi: https://example.invalid/match_pip-9.9.9-py3-none-any.whl
              name: match-pip
              version: 9.9.9
            - pypi: https://example.invalid/barepip-1.0.0-py3-none-any.whl
              name: barepip
              version: 1.0.0
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["featurepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["clang"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match-pip"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepip"])
        assertFalse(statuses.containsKey("lockonly"))
        put(
            "pixi.toml",
            File(temp.root, "pixi.toml").readText() +
                "\n[tasks]\nbuild = \"\"\"\npython -c \"print(1)\"\n\"\"\"\n",
        )
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["matchpkg"])
        assertTrue(report.notes.any { it.contains("No pixi or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun versionFiveAndMalformedLockFailClosed() {
        put("pixi.toml", "[dependencies]\nr = \">=4.3,<5\"\n")
        put(
            "pixi.lock",
            """
            version: 5
            environments:
              default:
                packages: {}
            packages:
            - kind: conda
              name: r
              version: '4.3.3'
            """.trimIndent() + "\n",
        )
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["r"])

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("pixi.toml", "[dependencies]\nr = \"==4.3.3\"\n")
        put("pixi.lock", "version: 4\npackages: []\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("pixi: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("pixi.toml", "[dependencies]\nr = \"==4.3.3\"\nr = \"==4.4.0\"\n")
        put("pixi.lock", "version: 6\npackages:\n- conda: https://example.invalid/linux-64/r-4.3.3-0.conda\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("pixi.toml", "[dependencies]\nr = \"==4.3.3\"\n")
        put(
            "pixi.lock",
            """
            version: 6
            packages:
            - conda: https://example.invalid/linux-64/r-4.3.3-0.conda
            - conda: https://example.invalid/osx-64/r-4.4.0-0.conda
            """.trimIndent() + "\n",
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("pixi.toml", "[dependencies]\nr = \"==4.3.3\"\n")
        put("real.lock", "version: 6\npackages:\n- conda: https://example.invalid/linux-64/r-4.3.3-0.conda\n")
        Files.createSymbolicLink(File(temp.root, "pixi.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
