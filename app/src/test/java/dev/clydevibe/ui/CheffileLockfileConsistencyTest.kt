package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CheffileLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Cheffile" }.associate { it.name to it.status }

    @Test fun comparesExactVersionsAndLeavesOtherDeclarationsUnchecked() {
        put(
            "Cheffile",
            """
            site "http://community.opscode.com/api/v1"
            cookbook 'apt', '2.4.0'
            cookbook 'mysql'
            cookbook 'vim', '>= 1.0.0'
            cookbook 'nodejs', git: 'https://github.com/example/nodejs-cookbook'
            cookbook "git", {}
            cookbook 'missing', '1.0.0'
            """.trimIndent() + "\n",
        )
        put(
            "Cheffile.lock",
            """
            SITE
              remote: http://community.opscode.com/api/v1
              specs:
                apt (2.4.0)
                mysql (5.3.6)
                  yum (>= 0.0.0)
                vim (1.1.2)
                git (4.3.4)
            GIT
              remote: https://github.com/example/nodejs-cookbook
              ref: master
              sha: e2415cd8c4e03dccf21d7ef6ca31e1c5c81467ca
              specs:
                nodejs (1.3.0)

            DEPENDENCIES
              apt (= 2.4.0)
              mysql (>= 0)
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "apt" to LockfileConsistencyCheck.Status.MATCH,
                "mysql" to LockfileConsistencyCheck.Status.UNCHECKED,
                "vim" to LockfileConsistencyCheck.Status.UNCHECKED,
                "nodejs" to LockfileConsistencyCheck.Status.UNCHECKED,
                "git" to LockfileConsistencyCheck.Status.UNCHECKED,
                "missing" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.startsWith("Cheffile:") && it.contains("No Librarian-Chef command was executed") })
    }

    @Test fun failsClosedOnUnsupportedRubyAndLinkedLock() {
        put("Cheffile", "cookbook 'apt'\ncookbook \"rvm\", :github => \"fnichol/chef-rvm\", \"rubies\" => [\"2.1.7\"]\n")
        put("Cheffile.lock", "SITE\n  remote: http://community.opscode.com/api/v1\n  specs:\n    apt (2.4.0)\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Cheffile: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Cheffile", "cookbook 'apt', '2.4.0'\n")
        put("real.lock", "SITE\n  remote: http://community.opscode.com/api/v1\n  specs:\n    apt (2.4.0)\n")
        Files.createSymbolicLink(File(temp.root, "Cheffile.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Cheffile: comparison unavailable") })
    }
}
