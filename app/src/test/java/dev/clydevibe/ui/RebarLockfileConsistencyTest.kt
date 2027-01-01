package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class RebarLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Rebar" }.associate { it.name to it.status }

    @Test fun comparesExactDependencyVersions() {
        put(
            "rebar.config",
            """
            {deps, [
              {matchpkg, "1.2.3"},
              {differentpkg, "2.0.0"},
              {missingpkg, "3.0.0"},
              {rangepkg, "~> 1.0.0"},
              barepkg,
              {gitpkg, {git, "https://github.com/example/gitpkg.git", {branch, "main"}}},
              {uuid, "2.0.7", {pkg, uuid_erl}}
            ]}.
            """.trimIndent(),
        )
        put(
            "rebar.lock",
            """
            {"1.2.0",
            [{<<"matchpkg">>,{pkg,<<"matchpkg">>,<<"1.2.3">>},0},
             {<<"differentpkg">>,{pkg,<<"differentpkg">>,<<"9.9.9">>},0},
             {<<"rangepkg">>,{pkg,<<"rangepkg">>,<<"1.4.0">>},0},
             {<<"barepkg">>,{pkg,<<"barepkg">>,<<"1.0.0">>},0},
             {<<"gitpkg">>,
              {git,"https://github.com/example/gitpkg.git",
                   {ref,"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}},
              0},
             {<<"uuid">>,{pkg,<<"uuid_erl">>,<<"2.0.7">>},0},
             {<<"lockonly">>,{pkg,<<"lockonly">>,<<"1.0.0">>},1}]}.
            [
            {pkg_hash, [
             {<<"matchpkg">>, <<"AA">>}]}
            ].
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["differentpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["gitpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["uuid"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("does not prove fetched dependencies") })
    }

    @Test fun duplicatesProfilesSymlinkAndMalformedFailClosed() {
        put("rebar.config", "{deps, [{dup, \"1.0.0\"}, {dup, \"1.0.1\"}]}.\n")
        put("rebar.lock", "{[{<<\"dup\">>,{pkg,<<\"dup\">>,<<\"1.0.0\">>},0}]}.\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("rebar.config", "{deps, [{child, \"1.0.0\"}]}.\n{profiles, [{test, [{deps, [{other, \"1.0.0\"}]}]}]}.\n")
        put("rebar.lock", "{[{<<\"child\">>,{pkg,<<\"child\">>,<<\"1.0.0\">>},0}]}.\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("rebar.config", "{deps, [{linked, \"1.0.0\"}]}.\n")
        put("real.lock", "{[{<<\"linked\">>,{pkg,<<\"linked\">>,<<\"1.0.0\">>},0}]}.\n")
        Files.createSymbolicLink(File(temp.root, "rebar.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("rebar.config", "{deps, [{broken, \"1.0.0\"}]}.\n")
        put("rebar.lock", "{\"1.2.0\",[{<<\"broken\">>,{pkg,<<\"broken\">>,<<\"not a version\">>},0}]}.\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("rebar.config", "{deps, [{child, \"1.0.0\"}]}.\n")
        put("rebar.lock", "not a lock\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.contains("comparison unavailable") })
    }

    @Test fun missingConfigAndAbsentLockStayQuiet() {
        put("rebar.lock", "{[]}.\n")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "Rebar" })
        assertTrue(missing.notes.any { it.contains("no rebar.config") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("rebar.config", "{deps, [{child, \"1.0.0\"}]}.\n")
        val absent = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(absent.rows.none { it.ecosystem == "Rebar" })
    }
}
