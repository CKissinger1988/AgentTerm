package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ConanLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Conan" }.associate { it.name to it.status }

    @Test fun comparesExactConanfileReferences() {
        put(
            "conanfile.txt",
            """
            [requires]
            fmt/9.0.0
            zlib/1.2.13
            missing/1.0.0
            range/[>1.0 <2.0]

            [tool_requires]
            cmake/3.23.5#abc
            """.trimIndent(),
        )
        put(
            "conan.lock",
            """
            {
              "version": "0.5",
              "requires": [
                "fmt/9.0.0#ca4ae2047ef0ccd7d2210d8d91bd0e02%1675126491.773",
                "zlib/1.3.1#13c96f538b52e1600c40b88994de240f%1667396813.733",
                "range/1.5.0#aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa%1",
                "lock-only/1.0.0#bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb%1"
              ],
              "build_requires": [
                "cmake/3.23.5#5f184bc602682bcea668356d75e7563b%1676913225.027"
              ],
              "python_requires": []
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["fmt"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["zlib"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["range"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["cmake"])
        assertFalse(report.rows.any { it.name == "lock-only" })
        assertTrue(report.notes.any { it.contains("No conan command was executed") })
        assertFalse(report.toString().contains("1.3.1"))
    }

    @Test fun versionFourLockSkipsConsumerNode() {
        put("conanfile.txt", "[requires]\nfmt/9.0.0\n")
        put(
            "conan.lock",
            """
            {
              "version": "0.4",
              "graph_lock": {
                "nodes": {
                  "0": { "path": "conanfile.txt" },
                  "1": { "ref": "fmt/9.0.0#ca4ae2047ef0ccd7d2210d8d91bd0e02" }
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["fmt"])
    }

    @Test fun bothConanfilesFailClosed() {
        put("conanfile.txt", "[requires]\nfmt/9.0.0\n")
        put("conanfile.py", "from conan import ConanFile\n")
        put("conan.lock", """{"version":"0.5","requires":["fmt/9.0.0#abc%1"]}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Conan: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Conan" })
    }

    @Test fun pythonRecipeIsNotCompared() {
        put("conanfile.py", "from conan import ConanFile\n")
        put("conan.lock", """{"version":"0.5","requires":["fmt/9.0.0#abc%1"]}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Conan: conanfile.py is not compared") })
        assertTrue(report.rows.none { it.ecosystem == "Conan" })
    }

    @Test fun symlinkedLockFailsClosed() {
        put("conanfile.txt", "[requires]\nfmt/9.0.0\n")
        val target = File(temp.root, "conan.lock.target")
        target.writeText("""{"version":"0.5","requires":["fmt/9.0.0#abc%1"]}""")
        Files.createSymbolicLink(File(temp.root, "conan.lock").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Conan: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Conan" })
    }

    @Test fun userChannelMismatchIsDifferentAndMultipleVersionsStayUnchecked() {
        put(
            "conanfile.txt",
            """
            [requires]
            fmt/9.0.0@user/stable
            zlib/1.2.13
            """.trimIndent(),
        )
        put(
            "conan.lock",
            """
            {
              "version": "0.5",
              "requires": [
                "fmt/9.0.0@user/testing#abc%1",
                "zlib/1.2.13#def%1",
                "zlib/1.3.0#ghi%1"
              ]
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["fmt"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["zlib"])
    }

    @Test fun absentLockDoesNotRunCheck() {
        put("conanfile.txt", "[requires]\nfmt/9.0.0\n")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "Conan" })
    }
}
