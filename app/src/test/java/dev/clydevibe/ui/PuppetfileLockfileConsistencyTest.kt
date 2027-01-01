package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PuppetfileLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Puppetfile" }.associate { it.name to it.status }

    @Test fun comparesExactVersionsAndLeavesOtherDeclarationsUnchecked() {
        put(
            "Puppetfile",
            """
            forge "https://forge.puppetlabs.com"
            mod 'puppetlabs/stdlib', '4.2.0'
            mod 'puppetlabs/apt'
            mod 'saz/locales', '>= 2.0.0'
            mod 'puppetlabs/ruby', :git => 'git://example.invalid/ruby.git'
            mod 'missing/mod', '1.0.0'
            """.trimIndent() + "\n",
        )
        put(
            "Puppetfile.lock",
            """
            FORGE
              remote: https://forge.puppetlabs.com
              specs:
                puppetlabs-stdlib (4.2.0)
                  puppetlabs-apt (>= 0)
                puppetlabs-apt (1.8.0)
                saz/locales (2.0.0)
            GIT
              remote: git://example.invalid/ruby.git
              ref: master
              sha: bfcd2c063c69919a98d43635bf15870766e7d070
              specs:
                puppetlabs/ruby (0.0.2)

            DEPENDENCIES
              puppetlabs-stdlib (= 4.2.0)
              puppetlabs/ruby (>= 0)
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "puppetlabs/stdlib" to LockfileConsistencyCheck.Status.MATCH,
                "puppetlabs/apt" to LockfileConsistencyCheck.Status.UNCHECKED,
                "saz/locales" to LockfileConsistencyCheck.Status.UNCHECKED,
                "puppetlabs/ruby" to LockfileConsistencyCheck.Status.UNCHECKED,
                "missing/mod" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.startsWith("Puppetfile:") && it.contains("No librarian-puppet command was executed") })
    }

    @Test fun failsClosedOnUnsupportedRubySymlinkAndMissingManifest() {
        put("Puppetfile", "mod 'puppetlabs/stdlib', '4.2.0'\nboxen \"osx\"\n")
        put("Puppetfile.lock", "FORGE\n  remote: https://forge.puppetlabs.com\n  specs:\n    puppetlabs-stdlib (4.2.0)\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Puppetfile: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Puppetfile.lock", "FORGE\n  remote: https://forge.puppetlabs.com\n  specs:\n    puppetlabs-stdlib (4.2.0)\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Puppetfile: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Puppetfile", "mod 'puppetlabs/stdlib', '4.2.0'\n")
        put("real.lock", "FORGE\n  remote: https://forge.puppetlabs.com\n  specs:\n    puppetlabs-stdlib (4.2.0)\n")
        Files.createSymbolicLink(File(temp.root, "Puppetfile.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Puppetfile: comparison unavailable") })
    }
}
