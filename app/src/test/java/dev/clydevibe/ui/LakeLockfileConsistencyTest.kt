package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LakeLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "lake" }.associate { it.name to it.status }

    @Test fun comparesCommitsTagsAndLeavesUnpinnedRequiresUnchecked() {
        put(
            "lakefile.toml",
            """
            [[require]]
            name = "commitpkg"
            git = "https://github.com/example/commitpkg.git"
            rev = "0123456789abcdef0123456789abcdef01234567"
            [[require]]
            name = "tagpkg"
            rev = "v1.2.3"
            [[require]]
            name = "diffpkg"
            rev = "v1.0.0"
            [[require]]
            name = "plain"
            git = "https://github.com/example/plain.git"
            [[require]]
            name = "branchpkg"
            git = "https://github.com/example/branchpkg.git"
            rev = "main"
            [[require]]
            name = "localpkg"
            path = "localpkg"
            rev = "main"
            [[require]]
            name = "missing"
            rev = "v9.9.9"
            """.trimIndent() + "\n",
        )
        put(
            "lake-manifest.json",
            """
            {
              "packages": [
                {"name":"commitpkg","type":"git","rev":"0123456789abcdef0123456789abcdef01234567","url":"https://github.com/example/commitpkg","inputRev":null,"inherited":false},
                {"name":"tagpkg","type":"git","rev":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","url":"https://github.com/example/tagpkg","inputRev":"v1.2.3","inherited":false},
                {"name":"diffpkg","type":"git","rev":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","url":"https://github.com/example/diffpkg","inputRev":"v1.0.1","inherited":false},
                {"name":"plain","type":"git","rev":"cccccccccccccccccccccccccccccccccccccccc","url":"https://github.com/example/plain.git","inputRev":null,"inherited":false},
                {"name":"branchpkg","type":"git","rev":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee","url":"https://github.com/example/branchpkg.git","inputRev":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee","inherited":false},
                {"name":"localpkg","type":"path","inherited":false,"dir":"localpkg"},
                {"name":"inherited","type":"git","rev":"dddddddddddddddddddddddddddddddddddddddd","url":"https://github.com/example/inherited","inputRev":"main","inherited":true}
              ]
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["commitpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["tagpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["plain"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["branchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["localpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertNull(statuses["inherited"])
        assertTrue(report.notes.any { it.contains("No lake command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun leanManifestAndLinkedLocksFailClosed() {
        put("lakefile.lean", "require mathlib from git \"https://example.invalid/mathlib\"\n")
        put("lake-manifest.json", """{"packages":[]}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("lake: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("lakefile.toml", "[[require]]\nname = \"mathlib\"\nrev = \"v1.0.0\"\n")
        put("real.json", """{"packages":[{"name":"mathlib","type":"git","rev":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","url":"https://example.invalid/mathlib","inputRev":"v1.0.0","inherited":false}]}""")
        Files.createSymbolicLink(File(temp.root, "lake-manifest.json").toPath(), File(temp.root, "real.json").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
