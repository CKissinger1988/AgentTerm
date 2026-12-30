package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NpmDependencyAuditTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }

    @Test fun comparesRootDeclarationsWithoutExposingRawSpecs() {
        put("package.json", """{"dependencies":{"same":"^1","different":"https://secret.example/token","missing":"1"},"devDependencies":{"@scope/tool":"2"}}""")
        put("package-lock.json", """{"lockfileVersion":3,"packages":{"":{"dependencies":{"same":"^1","different":"other","old":"1"},"devDependencies":{"@scope/tool":"2"}},"node_modules/missing":{"version":"1"}}}""")
        val report = NpmDependencyAudit.inspect(temp.root)
        assertEquals("package-lock.json", report.lockName)
        val statuses = report.rows.associate { it.name to it.status }
        assertEquals(NpmDependencyAudit.Status.MATCH, statuses["same"])
        assertEquals(NpmDependencyAudit.Status.MATCH, statuses["@scope/tool"])
        assertEquals(NpmDependencyAudit.Status.DIFFERENT, statuses["different"])
        assertEquals(NpmDependencyAudit.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(NpmDependencyAudit.Status.LOCK_ONLY, statuses["old"])
        assertFalse(report.toString().contains("secret.example"))
    }

    @Test fun shrinkwrapTakesPrecedenceAndUnsupportedOrMalformedDataIsUnavailable() {
        put("package.json", """{"dependencies":{"foo":"1"}}""")
        put("package-lock.json", """{"lockfileVersion":3,"packages":{"":{"dependencies":{"foo":"1"}}}}""")
        put("npm-shrinkwrap.json", """{"lockfileVersion":2,"packages":{"":{"dependencies":{"foo":"2"}}}}""")
        assertEquals("npm-shrinkwrap.json", NpmDependencyAudit.inspect(temp.root).lockName)
        assertEquals(NpmDependencyAudit.Status.DIFFERENT, NpmDependencyAudit.inspect(temp.root).rows.single().status)
        put("npm-shrinkwrap.json", """{"lockfileVersion":1}""")
        assertNull(NpmDependencyAudit.inspect(temp.root).lockName)
        assertTrue(NpmDependencyAudit.inspect(temp.root).rows.isEmpty())
        put("npm-shrinkwrap.json", """{"lockfileVersion":3,"packages":{"":{"dependencies":{"foo":false}}}}""")
        assertNull(NpmDependencyAudit.inspect(temp.root).lockName)
    }

    @Test fun noLockAndOversizedLockNeverClaimMatch() {
        put("package.json", "{}")
        assertNull(NpmDependencyAudit.inspect(temp.root).lockName)
        put("package-lock.json", " ".repeat(2 * 1024 * 1024 + 1))
        assertNull(NpmDependencyAudit.inspect(temp.root).lockName)
    }
}
