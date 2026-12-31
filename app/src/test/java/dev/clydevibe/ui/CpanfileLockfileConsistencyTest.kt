package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CpanfileLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "cpanfile" }.associate { it.name to it.status }

    private fun snapshot(vararg provides: String) =
        "# carton snapshot format: version 1.0\nDISTRIBUTIONS\n  Demo-Dist-1.0\n    pathname: D/DE/DEMO/Demo-Dist-1.0.tar.gz\n    provides:\n" +
            provides.joinToString("") { "      $it\n" } + "    requirements:\n      perl 0\n"

    @Test fun comparesExactCpanfilePins() {
        put(
            "cpanfile",
            """
            use strict;
            use warnings;
            requires 'perl', '5.010';
            requires 'Match::Pkg', '== 1.2.3';
            requires 'Diff::Pkg' => '== 2.0.0';
            requires 'Missing::Pkg', '== 3.0.0';
            requires 'Minimum::Pkg', '1.0';
            requires 'Range::Pkg', '>=1.011';
            requires 'Bare::Pkg';
            test_requires 'Test::More', '== 1.302190';
            on test => sub {
                requires 'Test::Deep', '== 1.130';
            };
            feature 'production' => sub {
                requires 'Starlet', '0.32';
            };
            author_requires 'Perl::Tidy' => '== 20260204';
            recommends 'Optional::Pkg', '== 9.9.9';
            """.trimIndent() + "\n",
        )
        put(
            "cpanfile.snapshot",
            snapshot(
                "Match::Pkg 1.2.3",
                "Diff::Pkg 9.9.9",
                "Minimum::Pkg 1.4.0",
                "Range::Pkg 1.2.0",
                "Bare::Pkg 1.0.0",
                "Test::More 1.302190",
                "Test::Deep 1.130",
                "Starlet 0.32",
                "Perl::Tidy 20260204",
                "Search::Elasticsearch::Client::8_0 1.00",
                "Trial::Pkg 0.085_04",
                "V::Pkg v1.0.3",
                "Lock::Only 1.0",
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["Match::Pkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["Diff::Pkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["Missing::Pkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["Minimum::Pkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["Range::Pkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["Bare::Pkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["Test::More"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["Test::Deep"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["Starlet"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["Perl::Tidy"])
        assertFalse(statuses.containsKey("perl"))
        assertFalse(statuses.containsKey("Optional::Pkg"))
        assertFalse(statuses.containsKey("Lock::Only"))
        assertTrue(report.notes.any { it.contains("No carton, cpanm, or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun malformedSnapshotDuplicateAndSymlinkFailClosed() {
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\n")
        put("cpanfile.snapshot", "not a snapshot\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("cpanfile: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\nrequires 'Match::Pkg', '== 1.2.4';\n")
        put("cpanfile.snapshot", snapshot("Match::Pkg 1.2.3"))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cpanfile", "requires 'Match::Pkg', '~> 1.0';\n")
        put("cpanfile.snapshot", snapshot("Match::Pkg 1.2.3"))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\n")
        put("real.snapshot", snapshot("Match::Pkg undef"))
        Files.createSymbolicLink(File(temp.root, "cpanfile.snapshot").toPath(), File(temp.root, "real.snapshot").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cpanfile", "requires 'Match::Pkg', '== 1.2.3';\n")
        put("cpanfile.snapshot", snapshot("Match::Pkg undef"))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun conflictingSnapshotVersionFailsClosedForExactPin() {
        put("cpanfile", "requires 'HTML::Element', '== 5.07';\n")
        put(
            "cpanfile.snapshot",
            "# carton snapshot format: version 1.0\nDISTRIBUTIONS\n  HTML-Tree-5.07\n    pathname: C/CJ/CJM/HTML-Tree-5.07.tar.gz\n    provides:\n      HTML::Element 5.07\n  HTML-Element-Extended-0.14\n    pathname: M/MS/MSISK/HTML-Element-Extended-0.14.tar.gz\n    provides:\n      HTML::Element 0.14\n",
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("cpanfile: comparison unavailable") })
    }
}
