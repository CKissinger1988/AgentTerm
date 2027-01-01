package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class XmakeLockConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "xmake" }.associate { it.name to it.status }

    private fun lock(vararg platforms: Pair<String, String>) = buildString {
        append("{\n  __meta__ = {\n    version = \"1.0\"\n  },\n")
        for ((platform, body) in platforms) {
            append("  [\"$platform\"] = {\n$body\n  },\n")
        }
        append("}\n")
    }

    private fun pkg(key: String, version: String) =
        """    ["$key"] = {
          version = "$version"
        },
""".trimIndent() + "\n"

    @Test fun comparesExactPinsAndLeavesRangesUnchecked() {
        put(
            "xmake.lua",
            """
            add_requires("match v1.0.0")
            add_requires("diff v2.0.0")
            add_requires("missing v3.0.0")
            add_requires("bare")
            add_requires("range >=1.0.0")
            add_requires("python 3.x")
            add_requires("opts v4.0.0", {configs = {shared = false}})
            """.trimIndent() + "\n",
        )
        put(
            "xmake-requires.lock",
            lock(
                "linux|x86_64" to buildString {
                    append(pkg("match v1.0.0#aaa", "v1.0.0"))
                    append(pkg("diff v2.0.0#bbb", "v2.0.1"))
                    append(pkg("bare#ccc", "1.0.0"))
                    append(pkg("range >=1.0.0#ddd", "1.2.0"))
                    append(pkg("python 3.x#fff", "3.12.3"))
                    append(pkg("opts v4.0.0#eee", "v4.0.0"))
                },
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "match" to LockfileConsistencyCheck.Status.MATCH,
                "diff" to LockfileConsistencyCheck.Status.DIFFERENT,
                "missing" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
                "bare" to LockfileConsistencyCheck.Status.UNCHECKED,
                "range" to LockfileConsistencyCheck.Status.UNCHECKED,
                "python" to LockfileConsistencyCheck.Status.UNCHECKED,
                "opts" to LockfileConsistencyCheck.Status.MATCH,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.startsWith("xmake:") && it.contains("No xmake command was executed") })
    }

    @Test fun conflictingPlatformVersionsStayUnchecked() {
        put("xmake.lua", "add_requires(\"plat v1.0.0\")\n")
        put(
            "xmake-requires.lock",
            lock(
                "linux|x86_64" to pkg("plat v1.0.0#a", "v1.0.0"),
                "windows|x86_64" to pkg("plat v1.0.0#b", "v1.0.1"),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, rows(report)["plat"])
    }

    @Test fun nestedIncludesWithoutRootRequiresProduceNoteOnly() {
        put(
            "xmake.lua",
            """
            includes("src")
            target("demo")
              set_kind("binary")
            """.trimIndent() + "\n",
        )
        put(
            "xmake-requires.lock",
            lock("linux|x86_64" to pkg("nested v1.0.0#aa", "v1.0.0")),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.rows.none { it.ecosystem == "xmake" })
        assertTrue(report.notes.any { it.contains("nested xmake.lua files are not scanned") })
    }

    @Test fun failsClosedOnDuplicateDeclarationSymlinkOrMalformedLock() {
        put("xmake.lua", "add_requires(\"dup v1.0.0\")\nadd_requires(\"dup v1.0.0\")\n")
        put("xmake-requires.lock", lock("linux|x86_64" to pkg("dup v1.0.0#a", "v1.0.0")))
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("xmake: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("xmake.lua", "add_requires(\"dup v1.0.0\")\n")
        put("real.lock", lock("linux|x86_64" to pkg("dup v1.0.0#a", "v1.0.0")))
        Files.createSymbolicLink(File(temp.root, "xmake-requires.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("xmake: comparison unavailable") })
    }
}