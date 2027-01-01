package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class BrewfileLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Homebrew" }.associate { it.name to it.status }

    @Test fun comparesPinnedAndUnpinnedBrewfileEntries() {
        put(
            "Brewfile",
            """
            # tools
            brew "matchpkg", version: "1.2.3"
            brew 'diffpkg', version: '2.0.0'
            brew "missingpkg"
            brew "barepkg"
            cask "firefox", version: "120.0"
            tap "a7ex/homebrew-formulae", trusted: true
            tap "missing/tap"
            """.trimIndent() + "\n",
        )
        put(
            "Brewfile.lock.json",
            """
            {
              "entries": {
                "brew": {
                  "matchpkg": { "version": "1.2.3" },
                  "diffpkg": { "version": "9.9.9" },
                  "barepkg": { "version": "1.4.0" },
                  "lockonly": { "version": "1.0.0" }
                },
                "cask": {
                  "firefox": { "version": "120.0" }
                },
                "tap": {
                  "a7ex/formulae": { "revision": "abc123" }
                }
              }
            }
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["firefox"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["a7ex/formulae"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing/tap"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No brew or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun malformedLockDuplicateAndSymlinkFailClosed() {
        put("Brewfile", "brew \"swiftlint\"\n")
        put("Brewfile.lock.json", "{")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Homebrew: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Brewfile", "brew \"swiftlint\"\nbrew \"swiftlint\"\n")
        put("Brewfile.lock.json", """{"entries":{"brew":{"swiftlint":{"version":"0.53.0"}}}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Brewfile", "mas \"Xcode\", id: 497799835\n")
        put("Brewfile.lock.json", """{"entries":{"brew":{"swiftlint":{"version":"0.53.0"}}}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Brewfile", "brew \"swiftlint\"\n")
        put("real.lock.json", """{"entries":{"brew":{"swiftlint":{"version":"0.53.0"}}}}""")
        Files.createSymbolicLink(File(temp.root, "Brewfile.lock.json").toPath(), File(temp.root, "real.lock.json").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Brewfile", "brew \"swiftlint\"\n")
        put("Brewfile.lock.json", """{"entries":{"brew":{"swiftlint":{"version":"0.53.0"},"swiftlint":{"version":"0.54.0"}}}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
