package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class StackLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Stack" }.associate { it.name to it.status }

    @Test fun comparesHackageExtraDeps() {
        put(
            "stack.yaml",
            """
            snapshot: lts-21.0
            extra-deps:
            - acme-missiles-0.3
            - hackage: Cabal-syntax-3.10.1.0@rev:0
            - missing-pkg-1.2.3
            - different-pkg-1.0.0
            - git: https://example.test/repo.git
              commit: abcdef1
            """.trimIndent(),
        )
        put(
            "stack.yaml.lock",
            """
            packages:
            - completed:
                hackage: acme-missiles-0.3@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa,10
                pantry-tree:
                  sha256: bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
                  size: 20
              original:
                hackage: acme-missiles-0.3
            - completed:
                hackage: Cabal-syntax-3.10.1.0@sha256:cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc,11
              original:
                hackage: Cabal-syntax-3.10.1.0
            - completed:
                hackage: different-pkg-9.9.9@sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd,12
              original:
                hackage: different-pkg-9.9.9
            - completed:
                hackage: snapshot-only-1.0.0@sha256:eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee,13
              original:
                hackage: snapshot-only-1.0.0
            snapshots:
            - completed:
                sha256: ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff
                size: 1
                url: https://example.test/snapshot.yaml
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["acme-missiles"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["Cabal-syntax"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing-pkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["different-pkg"])
        assertTrue(statuses.values.contains(LockfileConsistencyCheck.Status.UNCHECKED))
        assertFalse(statuses.containsKey("snapshot-only"))
        assertTrue(report.notes.any { it.contains("does not prove a resolved build plan") })
    }

    @Test fun duplicatesSymlinkAndMalformedFailClosed() {
        put("stack.yaml", "extra-deps:\n- acme-missiles-0.3\n- acme-missiles-0.3\n")
        put("stack.yaml.lock", "packages:\n- completed:\n    hackage: acme-missiles-0.3@sha256:aa,1\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("stack.yaml", "extra-deps:\n- acme-missiles-0.3\n")
        put("real.lock", "packages:\n- completed:\n    hackage: acme-missiles-0.3@sha256:aa,1\n")
        Files.createSymbolicLink(File(temp.root, "stack.yaml.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("stack.yaml", "extra-deps:\n- not-a-pin\n")
        put("stack.yaml.lock", "packages:\n- completed:\n    hackage: acme-missiles-0.3@sha256:aa,1\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun missingManifestAndAbsentLockStayQuiet() {
        put("stack.yaml.lock", "packages:\n- completed:\n    hackage: acme-missiles-0.3@sha256:aa,1\n")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "Stack" })
        assertTrue(missing.notes.any { it.contains("no stack.yaml") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("stack.yaml", "extra-deps:\n- acme-missiles-0.3\n")
        val absent = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(absent.rows.none { it.ecosystem == "Stack" })
    }
}
