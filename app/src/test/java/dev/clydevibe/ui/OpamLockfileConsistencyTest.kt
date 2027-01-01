package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class OpamLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "opam" }.associate { it.name to it.status }

    @Test fun comparesExactDependsPins() {
        put(
            "demo.opam",
            """
            opam-version: "2.0"
            depends: [
              "matchpkg" {= "1.2.3"}
              "diffpkg" {= "2.0.0"}
              "missingpkg" {= "3.0.0"}
              "rangepkg" {>= "1.0"}
              "barepkg"
              "filterpkg" {with-test}
              "previewpkg" {= "v0.18~preview.130.91+190" & with-test}
              "menhirCST" {= "20260209"}
            ]
            """.trimIndent() + "\n",
        )
        put(
            "demo.opam.locked",
            """
            opam-version: "2.0"
            depends: [
              "matchpkg" {= "1.2.3"}
              "diffpkg" {= "9.9.9"}
              "rangepkg" {= "1.4.0"}
              "barepkg" {= "1.0.0"}
              "filterpkg" {= "0.26.2+ox1" & with-test}
              "previewpkg" {= "v0.18~preview.130.91+190"}
              "menhirCST" {= "20260209"}
              "lockonly" {= "base"}
            ]
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["filterpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["previewpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["menhirCST"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No opam or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun mismatchedNamesMultipleFilesAndMalformedLockFailClosed() {
        put("demo.opam", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        put("other.opam.locked", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("opam: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.opam", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        put("other.opam", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        put("demo.opam.locked", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.opam", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        put("demo.opam.locked", "depends: [\n  \"pkg\"\n]\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.opam", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n  \"pkg\" {= \"1.0.1\"}\n]\n")
        put("demo.opam.locked", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.opam", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        put("real.locked", "depends: [\n  \"pkg\" {= \"1.0.0\"}\n]\n")
        Files.createSymbolicLink(File(temp.root, "demo.opam.locked").toPath(), File(temp.root, "real.locked").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
