package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LockfileConsistencyCheckTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.associate { (it.ecosystem to it.name) to it.status }

    @Test fun comparesComposerCargoPipfileAndBundlerDeclarationsStatically() {
        put("composer.json", """{"require":{"acme/same":"1.2.3","acme/diff":"1.0.0","acme/missing":"2.0.0","acme/range":"^1.0","php":">=8.1"},"require-dev":{"acme/tool":"v3.0.0"}}""")
        put("composer.lock", """{"packages":[{"name":"acme/same","version":"v1.2.3"},{"name":"acme/diff","version":"1.1.0"},{"name":"acme/range","version":"1.2.0"},{"name":"acme/transitive","version":"9.0.0"}],"packages-dev":[{"name":"acme/tool","version":"3.0.0"}]}""")
        put("Cargo.toml", """
            [package]
            name = "demo"
            version = "0.1.0"

            [dependencies]
            serde = "=1.0.200"
            log = "0.4.21"
            diff = "=2.0.0"
            missing = "=3.0.0"
            range = ">=1.0.0"

            [dev-dependencies]
            tempfile = "3.10.1"
        """.trimIndent())
        put("Cargo.lock", """
            version = 3

            [[package]]
            name = "serde"
            version = "1.0.200"
            checksum = "abc"

            [[package]]
            name = "log"
            version = "0.4.22"

            [[package]]
            name = "diff"
            version = "2.1.0"

            [[package]]
            name = "range"
            version = "1.5.0"

            [[package]]
            name = "tempfile"
            version = "3.10.1"

            [[package]]
            name = "transitive"
            version = "9.9.9"
        """.trimIndent())
        put("Pipfile", """
            [packages]
            requests = "==2.32.3"
            flask = "*"
            range = ">=1.0"
            missing = "==1.0"

            [dev-packages]
            pytest = "==8.2.0"
        """.trimIndent())
        put("Pipfile.lock", """{"default":{"requests":{"version":"==2.32.3"},"flask":{"version":"==3.0.3"},"range":{"version":"==1.0.0"},"transitive":{"version":"==9.0.0"}},"develop":{"pytest":{"version":"==8.2.0"}}}""")
        put("Gemfile", """
            source "https://rubygems.org"
            gem "rake", "13.1.0"
            gem "diff", "1.0.0"
            gem "missing", "2.0.0"
            gem "range", "~> 1.0"
            group :test do
              gem "minitest", "5.20.0"
            end
        """.trimIndent())
        put("Gemfile.lock", """
            GEM
              remote: https://rubygems.org/
              specs:
                diff (1.1.0)
                minitest (5.20.0)
                rake (13.1.0)
                range (1.2.0)
                transitive (9.0.0)

            PLATFORMS
              ruby
        """.trimIndent())

        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        val match = LockfileConsistencyCheck.Status.MATCH
        val different = LockfileConsistencyCheck.Status.DIFFERENT
        val missing = LockfileConsistencyCheck.Status.MISSING_FROM_LOCK
        val unchecked = LockfileConsistencyCheck.Status.UNCHECKED
        assertEquals(match, s["Composer" to "acme/same"])
        assertEquals(match, s["Composer" to "acme/tool"])
        assertEquals(different, s["Composer" to "acme/diff"])
        assertEquals(missing, s["Composer" to "acme/missing"])
        assertEquals(unchecked, s["Composer" to "acme/range"])
        assertFalse("php" in s.keys.map { it.second })
        assertFalse("acme/transitive" in s.keys.map { it.second })

        assertEquals(match, s["Cargo" to "serde"])
        assertEquals(match, s["Cargo" to "log"])
        assertEquals(different, s["Cargo" to "diff"])
        assertEquals(missing, s["Cargo" to "missing"])
        assertEquals(unchecked, s["Cargo" to "range"])
        assertEquals(match, s["Cargo" to "tempfile"])

        assertEquals(match, s["Pipfile" to "requests"])
        assertEquals(match, s["Pipfile" to "flask"])
        assertEquals(match, s["Pipfile" to "pytest"])
        assertEquals(unchecked, s["Pipfile" to "range"])
        assertEquals(missing, s["Pipfile" to "missing"])

        assertEquals(match, s["Bundler" to "rake"])
        assertEquals(match, s["Bundler" to "minitest"])
        assertEquals(different, s["Bundler" to "diff"])
        assertEquals(missing, s["Bundler" to "missing"])
        assertEquals(unchecked, s["Bundler" to "range"])
        assertEquals(4, report.notes.size)
        assertTrue(report.notes.all { it.contains("No ") && it.contains("command was executed") })
        assertFalse(report.toString().contains("1.1.0"))
    }

    @Test fun missingLockMalformedInputEmptyProjectAndSymlinksAreHonest() {
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.single().startsWith("No supported root manifest"))
        put("composer.json", """{"require":{"acme/pkg":"1.0.0"}}""")
        var report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals("Composer: no composer.lock present.", report.notes.single())
        assertTrue(report.rows.isEmpty())

        put("composer.lock", "{broken")
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().contains("comparison unavailable"))
        assertTrue(report.rows.isEmpty())

        File(temp.root, "composer.lock").delete()
        put("Cargo.toml", "[dependencies]\nserde = { version = \"1.0\", features = [] }\n")
        put("Cargo.lock", "[[package]]\nname = \"serde\"\nversion = \"1.0.200\"\n")
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Composer:") })
        assertTrue(report.notes.any { it.startsWith("Cargo: comparison unavailable") })
        assertTrue(report.rows.isEmpty())

        val pin = put("outside.json", """{"default":{},"develop":{}}""")
        put("Pipfile", "[packages]\nrequests = \"==2.32.3\"\n")
        Files.createSymbolicLink(File(temp.root, "Pipfile.lock").toPath(), pin.toPath())
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Pipfile: comparison unavailable") })

        put("Gemfile", "gem \"rake\", \"13.1.0\"\n")
        put("Gemfile.lock", " ".repeat(2 * 1024 * 1024 + 1))
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Bundler: comparison unavailable") })

        put("Gemfile.lock", "GEM\n  specs:\n    rake (13.1.0)\n")
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["Bundler" to "rake"])
        assertEquals("Bundler", report.rows.single().ecosystem)
    }

    @Test fun uncheckedConstraintsStillReportMissingEntries() {
        put("Pipfile", "[packages]\nrequests = \">=2.0\"\nmissing = \">=1.0\"\n")
        put("Pipfile.lock", """{"default":{"requests":{"version":"==2.32.3"}},"develop":{}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Pipfile" to "requests"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["Pipfile" to "missing"])
    }
    @Test fun sharedComposerDevDependencyAndCargoMetadataDoNotCreateFalseMismatches() {
        put("composer.json", """{"require":{"acme/shared":"1.0.0"},"require-dev":{"acme/shared":"1.0.0"}}""")
        put("composer.lock", """{"packages":[{"name":"acme/shared","version":"v1.0.0"}],"packages-dev":[]}""")
        put("Cargo.toml", "[dependencies]\nexact = \"= 1.2.3\"\ncaret = \"1.2.3\"\ninvalid = \"=not-a-version\"\n")
        put("Cargo.lock", """
            [[package]]
            name = "exact"
            version = "1.2.3+build"
            [[package]]
            name = "caret"
            version = "1.3.0+build"
            [[package]]
            name = "invalid"
            version = "1.0.0"
        """.trimIndent())
        val rows = LockfileConsistencyCheck.inspectAll(temp.root).rows
        assertEquals(2, rows.count { it.ecosystem == "Composer" && it.status == LockfileConsistencyCheck.Status.MATCH })
        val s = rows.associate { it.name to it.status }
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["exact"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["caret"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["invalid"])
    }

    @Test fun parenthesizedGemCallsAreComparedButBlockCommentsIgnored() {
        put("Gemfile", """
            =begin
            gem "ignored", "1.0.0"
            =end
            gem("rake", "13.1.0") # simple call
            gem("other")
        """.trimIndent())
        put("Gemfile.lock", "GEM\n  specs:\n    rake (13.1.0)\n    other (1.0.0)\n")
        val rows = LockfileConsistencyCheck.inspectAll(temp.root).rows
        assertEquals(setOf("rake", "other"), rows.map { it.name }.toSet())
        assertTrue(rows.all { it.status == LockfileConsistencyCheck.Status.MATCH })
    }

    @Test fun poetryComparesOnlyExactProjectPinsAndNormalizesPythonNames() {
        put("pyproject.toml", """
            [project]
            dependencies = ["Requests==2.32.3", "different==1.0.0", "range>=1.0", "missing==1.0"]
        """.trimIndent())
        put("poetry.lock", """
            [[package]]
            name = "requests"
            version = "2.32.3"

            [[package]]
            name = "different"
            version = "1.1.0"

            [[package]]
            name = "range"
            version = "2.0.0"

            [[package]]
            name = "transitive"
            version = "9.0.0"
        """.trimIndent())
        val s = statuses(LockfileConsistencyCheck.inspectAll(temp.root))
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Poetry" to "Requests"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["Poetry" to "different"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Poetry" to "range"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["Poetry" to "missing"])
        assertFalse(s.keys.any { it.second == "transitive" })
    }

    @Test fun poetryMarksSourceAndDuplicateLockRecordsUncheckedAndRejectsUnsafeInputs() {
        put("pyproject.toml", """
            [tool.poetry.dependencies]
            python = "^3.11"
            linked = "==1.0.0"
            ambiguous = "==2.0.0"
        """.trimIndent())
        put("poetry.lock", """
            [[package]]
            name = "linked"
            version = "1.0.0"
            source = { type = "git" }

            [[package]]
            name = "ambiguous"
            version = "2.0.0"

            [[package]]
            name = "ambiguous"
            version = "2.0.0"
        """.trimIndent())
        var report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["Poetry" to "linked"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["Poetry" to "ambiguous"])
        assertFalse(statuses(report).keys.any { it.second == "python" })

        File(temp.root, "poetry.lock").delete()
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it == "Poetry: no poetry.lock present." })
        put("poetry.lock", """[[package]]\nname = "broken"\n""")
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Poetry: comparison unavailable") })

        put("poetry.lock", "[[package]]\nname = \"linked\"\nversion = \"1.0.0\"\n")
        File(temp.root, "poetry.lock").writeText(" ".repeat(LockfileConsistencyCheck.LOCK_BYTES + 1))
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Poetry: comparison unavailable") })

        val outside = put("outside.lock", "[[package]]\nname = \"linked\"\nversion = \"1.0.0\"\n")
        File(temp.root, "poetry.lock").delete()
        Files.createSymbolicLink(File(temp.root, "poetry.lock").toPath(), outside.toPath())
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Poetry: comparison unavailable") })
    }

    @Test fun poetryReadsMultilineArraysAndIgnoresNestedLockMetadata() {
        put("pyproject.toml", """
            [project]
            dependencies = [
                "Requests==2.32.3",
                "conditional>=1.0; python_version < '3.12'",
                "missing; extra == 'tests'",
                "single-equals=1.0.0",
            ]

            [tool.poetry.dependencies]
            python = "^3.11"
            literal = "1.2.3"
            equivalent = "=2.0.0"
            leading-zero = "01.0"
            marked = "==1.0.0"
        """.trimIndent())
        put("poetry.lock", """
            [[package]]
            name = "requests"
            version = "2.32.3"
            [package.dependencies]
            name = "not-a-package"
            version = "99.0.0"

            [[package]]
            name = "conditional"
            version = "1.0.0"

            [[package]]
            name = "literal"
            version = "1.2.3"

            [[package]]
            name = "equivalent"
            version = "2.0"

            [[package]]
            name = "leading-zero"
            version = "1.0"

            [[package]]
            name = "marked"
            version = "1.0.0"
            markers = "python_version < '3.12'"
        """.trimIndent())
        val s = statuses(LockfileConsistencyCheck.inspectAll(temp.root))
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Poetry" to "Requests"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Poetry" to "conditional"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Poetry" to "missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Poetry" to "single-equals"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Poetry" to "literal"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Poetry" to "equivalent"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Poetry" to "leading-zero"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Poetry" to "marked"])
        assertFalse(s.keys.any { it.second == "not-a-package" })
    }

    @Test fun poetryRejectsMalformedDependencyArraysAndLockHeaders() {
        put("pyproject.toml", "[project]\ndependencies = [ , \"demo==1.0.0\"]\n")
        put("poetry.lock", "[[package]]\nname = \"demo\"\nversion = \"1.0.0\"\n")
        var report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Poetry: comparison unavailable") })
        assertTrue(report.rows.isEmpty())

        put("pyproject.toml", "[project]\ndependencies = [\n  \"demo==1.0.0\",\n]\n")
        put("poetry.lock", "[[package]\nname = \"demo\"\nversion = \"1.0.0\"\n")
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Poetry: comparison unavailable") })
        assertTrue(report.rows.isEmpty())
    }
}
