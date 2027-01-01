package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SpackLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "spack" }.associate { it.name to it.status }

    private fun lock(version: Int, roots: String) = """
        {"_meta":{"file-type":"spack-lockfile","lockfile-version":$version},"roots":[$roots],"concrete_specs":{
          "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa":{"name":"matchpkg","version":"1.2.3"},
          "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb":{"name":"diffpkg","version":"9.9.9"},
          "cccccccccccccccccccccccccccccccc":{"name":"rangepkg","version":"1.4.0"},
          "dddddddddddddddddddddddddddddddd":{"name":"barepkg","version":"2.0.0"},
          "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee":{"name":"lockonly","version":"1.0.0"}
        }}
    """.trimIndent()

    @Test fun comparesExactSpackSpecs() {
        put(
            "spack.yaml",
            """
            spack:
              specs:
              - matchpkg@1.2.3/aaaaaaaa
              - diffpkg@2.0.0
              - missingpkg@3.0.0
              - rangepkg@1.4
              - barepkg
              - variantpkg+mpi
            """.trimIndent() + "\n",
        )
        put(
            "spack.lock",
            lock(
                6,
                """
                {"hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","spec":"matchpkg@1.2.3"},
                {"hash":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","spec":"diffpkg@9.9.9"},
                {"hash":"cccccccccccccccccccccccccccccccc","spec":"rangepkg@1.4.0"},
                {"hash":"dddddddddddddddddddddddddddddddd","spec":"barepkg"},
                {"hash":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee","spec":"lockonly"}
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["variantpkg"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No spack or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun malformedSpackLockFailsClosed() {
        put("spack.yaml", "spack:\n  specs:\n  - zlib@1.2.13\n")
        put(
            "spack.lock",
            """{"_meta":{"file-type":"spack-lockfile","lockfile-version":3},"roots":[{"hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","spec":"zlib"}],"concrete_specs":{"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa":{"name":"zlib","version":"1.2.13"}}}""",
        )
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["zlib"])

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("spack.yaml", "spack:\n  specs:\n  - zlib@1.2.13\n")
        put("spack.lock", """{"_meta":{"file-type":"spack-lockfile","lockfile-version":8},"roots":[],"concrete_specs":{}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("spack: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("spack.yaml", "spack:\n  specs:\n  - zlib\n  - zlib@1.2\n")
        put("spack.lock", """{"_meta":{"file-type":"spack-lockfile","lockfile-version":6},"roots":[],"concrete_specs":{}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("spack.yaml", "spack:\n  specs:\n  - zlib@1.2.13\n")
        put(
            "spack.lock",
            """{"_meta":{"file-type":"spack-lockfile","lockfile-version":6,"lockfile-version":3},"roots":[],"concrete_specs":{}}""",
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("spack.yaml", "spack:\n  specs:\n  - zlib@1.2.13\n")
        put("real.lock", """{"_meta":{"file-type":"spack-lockfile","lockfile-version":6},"roots":[],"concrete_specs":{}}""")
        Files.createSymbolicLink(File(temp.root, "spack.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
