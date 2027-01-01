package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CrystalLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Crystal" }.associate { it.name to it.status }

    @Test fun comparesExactShardVersions() {
        put(
            "shard.yml",
            """
            name: demo
            version: 0.1.0
            dependencies:
              match_shard:
                github: example/match
                version: 1.2.3
              different_shard:
                github: example/different
                version: "2.0.0"
              missing_shard:
                git: https://example.test/missing.git
                version: 3.0.0
              range_shard:
                github: example/range
                version: ~> 1.0.0
            development_dependencies:
              spec_shard:
                github: example/spec
                version: 0.4.1
            """.trimIndent(),
        )
        put(
            "shard.lock",
            """
            version: 2.0
            shards:
              match_shard:
                github: example/match
                version: 1.2.3
              different_shard:
                github: example/different
                version: 9.9.9
              range_shard:
                github: example/range
                version: 1.4.0
              spec_shard:
                github: example/spec
                version: 0.4.1
              lock_only:
                github: example/lock-only
                version: 1.0.0
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match_shard"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["different_shard"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing_shard"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range_shard"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["spec_shard"])
        assertFalse(statuses.containsKey("lock_only"))
        assertTrue(report.notes.any { it.contains("does not prove installed shards") })
    }

    @Test fun commentsPrereleaseAndCommitOnlyLockStayBounded() {
        put(
            "shard.yml",
            """
            name: demo # shard
            dependencies:
              meta_shard:
                github: example/meta
                version: '1.2.3-rc.1+build.5' # pin
              commit_shard:
                github: example/commit
                version: 1.0.0
            """.trimIndent(),
        )
        put(
            "shard.lock",
            """
            version: 2.0
            shards:
              meta_shard:
                github: example/meta
                version: 1.2.3-rc.1+build.5
              commit_shard:
                github: example/commit
                commit: abcdef1
            """.trimIndent(),
        )
        val statuses = statuses(LockfileConsistencyCheck.inspectAll(temp.root))
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["meta_shard"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["commit_shard"])
    }

    @Test fun duplicatesSymlinkAndMalformedFailClosed() {
        put(
            "shard.yml",
            """
            dependencies:
              dup:
                version: 1.0.0
            development_dependencies:
              dup:
                version: 2.0.0
            """.trimIndent(),
        )
        put("shard.lock", "version: 2.0\nshards:\n  dup:\n    version: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("shard.yml", "dependencies:\n  linked:\n    version: 1.0.0\n")
        put("real.lock", "shards:\n  linked:\n    version: 1.0.0\n")
        Files.createSymbolicLink(File(temp.root, "shard.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("shard.yml", "dependencies:\n  broken:\n    version: 1.0.0\n    mystery: yes\n")
        put("shard.lock", "shards:\n  broken:\n    version: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun missingManifestAndAbsentLockStayQuiet() {
        put("shard.lock", "shards:\n  child:\n    version: 1.0.0\n")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "Crystal" })
        assertTrue(missing.notes.any { it.contains("no shard.yml") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("shard.yml", "dependencies:\n  child:\n    version: 1.0.0\n")
        val absent = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(absent.rows.none { it.ecosystem == "Crystal" })
    }
}
