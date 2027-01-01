package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class DepsLockConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "deps" }.associate { it.name to it.status }

    private fun minimalLock(
        lockVersion: Int = 4,
        mvnPaths: List<String> = emptyList(),
        gitDeps: List<Pair<String, String>> = emptyList(),
    ) = buildString {
        appendLine("""{ "lock-version": $lockVersion, """)
        append("""  "git-deps": [""")
        append(
            gitDeps.joinToString(prefix = "\n", postfix = "\n  ],") { (lib, rev) ->
                """    { "lib": "$lib", "url": "https://example.com/$lib", "rev": "$rev" }"""
            },
        )
        append("""  "mvn-deps": [""")
        append(
            mvnPaths.joinToString(prefix = "\n", postfix = "\n  ]\n}") { path ->
                """    { "mvn-path": "$path", "mvn-repo": "https://repo1.maven.org/maven2/" }"""
            },
        )
    }

    @Test fun comparesMvnPinsWithDepsLock() {
        put(
            "deps.edn",
            """
            {:deps {cheshire/cheshire {:mvn/version "6.2.0"}
                    org.clojure/clojure {:mvn/version "1.11.2"}
                    org.clojure/tools.logging {:mvn/version "1.3.0"}}}
            """.trimIndent(),
        )
        put(
            "deps-lock.json",
            minimalLock(
                mvnPaths = listOf(
                    "cheshire/cheshire/6.2.0/cheshire-6.2.0.jar",
                    "cheshire/cheshire/6.2.0/cheshire-6.2.0.pom",
                    "org/clojure/clojure/1.12.4/clojure-1.12.4.jar",
                    "org/clojure/clojure/1.12.4/clojure-1.12.4.pom",
                ),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "cheshire/cheshire" to LockfileConsistencyCheck.Status.MATCH,
                "org.clojure/clojure" to LockfileConsistencyCheck.Status.DIFFERENT,
                "org.clojure/tools.logging" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.startsWith("deps:") && it.contains("No Clojure, clj, or Nix command was executed") })
    }

    @Test fun comparesGitShaAndUncheckedCoordinates() {
        put(
            "deps.edn",
            """
            {:deps {br.dev.zz/parc {:git/url "https://github.com/souenzzo/parc"
                                    :git/sha "76f0714e6b93a053d67d473c33dfc279dfb94d23"}
                    io.github.clojure/tools.build {:git/url "https://github.com/clojure/tools.build"
                                                    :git/tag "v0.10.7"}
                    local/lib {:local/root "../lib"}
                    bare/name {}}}
            """.trimIndent(),
        )
        put(
            "deps-lock.json",
            minimalLock(
                gitDeps = listOf(
                    "br.dev.zz/parc" to "76f0714e6b93a053d67d473c33dfc279dfb94d23",
                    "io.github.clojure/tools.build" to "573711ea65f7d324a6a6cdd3ac20cb30bba47e48",
                ),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "br.dev.zz/parc" to LockfileConsistencyCheck.Status.MATCH,
                "io.github.clojure/tools.build" to LockfileConsistencyCheck.Status.UNCHECKED,
                "local/lib" to LockfileConsistencyCheck.Status.UNCHECKED,
                "bare/name" to LockfileConsistencyCheck.Status.UNCHECKED,
            ),
            rows(report),
        )
    }

    @Test fun shortGitShaStaysUnchecked() {
        put("deps.edn", """{:deps {demo/lib {:git/sha "abc123"}}}""")
        put(
            "deps-lock.json",
            minimalLock(gitDeps = listOf("demo/lib" to "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, rows(report)["demo/lib"])
    }

    @Test fun noTopLevelDepsProducesNoRows() {
        put(
            "deps.edn",
            """{:paths ["src"] :aliases {:dev {:extra-deps {org.clojure/clojure {:mvn/version "1.12.0"}}}}}""",
        )
        put("deps-lock.json", minimalLock(lockVersion = 5))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(rows(report).isEmpty())
        assertTrue(report.notes.any { it.startsWith("deps: 0 matching") })
    }

    @Test fun aliasesAreNotCompared() {
        put(
            "deps.edn",
            """
            {:deps {org.clojure/clojure {:mvn/version "1.12.4"}}
             :aliases {:dev {:extra-deps {cider/cider-nrepl {:mvn/version "0.53.2"}}}}}
            """.trimIndent(),
        )
        put(
            "deps-lock.json",
            minimalLock(
                mvnPaths = listOf(
                    "org/clojure/clojure/1.12.4/clojure-1.12.4.jar",
                    "org/clojure/clojure/1.12.4/clojure-1.12.4.pom",
                ),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(mapOf("org.clojure/clojure" to LockfileConsistencyCheck.Status.MATCH), rows(report))
    }

    @Test fun parsesSnapshotClassifierAndPomPaths() {
        put(
            "deps.edn",
            """
            {:deps {clj-kondo/clj-kondo {:mvn/version "2026.12.08-SNAPSHOT"}
                    com.google.inject/guice {:mvn/version "4.2.2"}
                    com.googlecode.java-diff-utils/diffutils {:mvn/version "1.3.0"}}}
            """.trimIndent(),
        )
        put(
            "deps-lock.json",
            minimalLock(
                mvnPaths = listOf(
                    "clj-kondo/clj-kondo/2026.12.08-SNAPSHOT/clj-kondo-2026.12.08-20261225.220926-12.jar",
                    "clj-kondo/clj-kondo/2026.12.08-SNAPSHOT/clj-kondo-2026.12.08-20261225.220926-12.pom",
                    "com/google/inject/guice/4.2.2/guice-4.2.2-no_aop.jar",
                    "com/google/inject/guice/4.2.2/guice-4.2.2.pom",
                    "com/googlecode/java-diff-utils/diffutils/1.3.0/diffutils-1.3.0-sources.jar",
                    "com/googlecode/java-diff-utils/diffutils/1.3.0/diffutils-1.3.0.pom",
                ),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "clj-kondo/clj-kondo" to LockfileConsistencyCheck.Status.MATCH,
                "com.google.inject/guice" to LockfileConsistencyCheck.Status.MATCH,
                "com.googlecode.java-diff-utils/diffutils" to LockfileConsistencyCheck.Status.MATCH,
            ),
            rows(report),
        )
    }

    @Test fun lockVersionFiveParses() {
        put("deps.edn", """{:deps {cheshire/cheshire {:mvn/version "6.2.0"}}}""")
        put(
            "deps-lock.json",
            minimalLock(
                lockVersion = 5,
                mvnPaths = listOf("cheshire/cheshire/6.2.0/cheshire-6.2.0.jar"),
            ),
        )
        assertEquals(
            LockfileConsistencyCheck.Status.MATCH,
            rows(LockfileConsistencyCheck.inspectAll(temp.root))["cheshire/cheshire"],
        )
    }

    @Test fun releaseRangeAndUnsafeMavenVersionsStayBounded() {
        put(
            "deps.edn",
            """
            {:deps {demo/release {:mvn/version "RELEASE"}
                    demo/range {:mvn/version "[1.0,2.0)"}
                    cheshire/cheshire {:mvn/version "6.2.0"}}}
            """.trimIndent(),
        )
        put(
            "deps-lock.json",
            minimalLock(
                mvnPaths = listOf(
                    "demo/release/1.0.0/release-1.0.0.jar",
                    "demo/range/1.5.0/range-1.5.0.jar",
                    "cheshire/cheshire/6.2.0/cheshire-6.2.0.jar",
                ),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "demo/release" to LockfileConsistencyCheck.Status.UNCHECKED,
                "demo/range" to LockfileConsistencyCheck.Status.UNCHECKED,
                "cheshire/cheshire" to LockfileConsistencyCheck.Status.MATCH,
            ),
            rows(report),
        )

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("deps.edn", """{:deps {cheshire/cheshire {:mvn/version "6.2.0/../evil"}}}""")
        put("deps-lock.json", minimalLock(mvnPaths = listOf("cheshire/cheshire/6.2.0/cheshire-6.2.0.jar")))
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("deps: comparison unavailable") })
    }

    @Test fun failsClosedWhenManifestOrLockIsInvalidOrLinked() {
        put("deps-lock.json", minimalLock(mvnPaths = listOf("cheshire/cheshire/6.2.0/cheshire-6.2.0.jar")))
        val missingManifest = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missingManifest.notes.any { it.startsWith("deps: comparison unavailable") })
        assertTrue(rows(missingManifest).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("deps.edn", """{:deps {cheshire/cheshire {:mvn/version "6.2.0"}}}""")
        put("real.json", minimalLock(mvnPaths = listOf("cheshire/cheshire/6.2.0/cheshire-6.2.0.jar")))
        Files.createSymbolicLink(File(temp.root, "deps-lock.json").toPath(), File(temp.root, "real.json").toPath())
        val symlink = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(symlink.notes.any { it.startsWith("deps: comparison unavailable") })
        assertTrue(rows(symlink).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("deps.edn", """{:deps {cheshire/cheshire {:mvn/version "6.2.0"}}}""")
        put("deps-lock.json", "{ not json")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("deps: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("deps.edn", """{:deps {cheshire/cheshire {:mvn/version "6.2.0"}}}""")
        put(
            "deps-lock.json",
            minimalLock(
                mvnPaths = listOf(
                    "cheshire/cheshire/6.2.0/cheshire-6.2.0.jar",
                    "cheshire/cheshire/6.2.0/cheshire-6.2.0.jar",
                ),
            ),
        )
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("deps: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("deps.edn", """{:deps {cheshire/cheshire {:mvn/version "6.2.0"}}}""")
        put("deps-lock.json", minimalLock(lockVersion = 3))
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("deps: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("deps.edn", """{:deps {a/a {:mvn/version "1.0.0"} a/a {:mvn/version "2.0.0"}}}""")
        put("deps-lock.json", minimalLock())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("deps: comparison unavailable") })
    }
}
