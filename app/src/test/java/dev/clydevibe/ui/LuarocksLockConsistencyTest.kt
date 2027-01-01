package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LuarocksLockConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "luarocks" }.associate { "${it.section}:${it.name}" to it.status }

    @Test fun comparesRockspecPinsWithLuarocksLock() {
        put(
            "demo-1.0-1.rockspec",
            """
            dependencies = {
               "tl == 0.24.8",
               "luv == 1.0.0",
               "argparse",
               "lusc_luv >= 4.0",
               "lua >= 5.1",
               "missing == 1.0.0",
            }
            test_dependencies = { "tested == 0.5.0", "luacov" }
            """.trimIndent() + "\n",
        )
        put(
            "luarocks.lock",
            """
            return {
               dependencies = {
                  tl = "0.24.8-1",
                  luv = "2.0.0-1",
                  argparse = "0.7.2-1",
                  lusc_luv = "4.0.1-1",
                  ["lua-cjson"] = "2.1.0.10-1"
               },
            }
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "dependencies:tl" to LockfileConsistencyCheck.Status.MATCH,
                "dependencies:luv" to LockfileConsistencyCheck.Status.DIFFERENT,
                "dependencies:argparse" to LockfileConsistencyCheck.Status.UNCHECKED,
                "dependencies:lusc_luv" to LockfileConsistencyCheck.Status.UNCHECKED,
                "dependencies:lua" to LockfileConsistencyCheck.Status.UNCHECKED,
                "dependencies:missing" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
                "test_dependencies:tested" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
                "test_dependencies:luacov" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.startsWith("luarocks:") && it.contains("No LuaRocks command was executed") })
    }

    @Test fun failsClosedWhenRockspecOrLockIsAmbiguousOrLinked() {
        put("one.rockspec", "dependencies = { \"tl == 0.24.8\" }\n")
        put("two.rockspec", "dependencies = { \"tl == 0.24.8\" }\n")
        put("luarocks.lock", "return {\n dependencies = {\n tl = \"0.24.8-1\"\n }\n}\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("luarocks: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("luarocks.lock", "return {\n dependencies = {\n tl = \"0.24.8-1\"\n }\n}\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("luarocks: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("one.rockspec", "dependencies = { \"tl == 0.24.8\" }\n")
        put("real.lock", "return {\n dependencies = {\n tl = \"0.24.8-1\"\n }\n}\n")
        Files.createSymbolicLink(File(temp.root, "luarocks.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("luarocks: comparison unavailable") })
    }
}
