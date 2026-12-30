package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GoChecksumInventoryTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, content: String) = File(temp.root, name).apply { writeText(content) }
    private val hash = "h1:" + "A".repeat(43) + "="
    private val mod = """
        module example.org/app
        go 1.23.1
        require example.org/one v1.2.3
        require (
          example.org/two v0.0.0-20260101000000-0123456789ab // indirect
          example.org/three v2.0.0
        )
    """.trimIndent()

    @Test fun exactVersionRecordsOnlyAndNoRawHashes() {
        put("go.mod", mod)
        put("go.sum", """
            example.org/one v1.2.3 $hash
            example.org/one v1.2.3/go.mod $hash
            example.org/two v0.0.0-20260101000000-0123456789ab/go.mod $hash
            example.org/three v2.0.1 $hash
            example.org/other v1.0.0 $hash
        """.trimIndent())
        val report = GoChecksumInventory.inspect(temp.root)
        assertTrue(report.available)
        val rows = report.rows.associateBy { it.module }
        assertTrue(rows.getValue("example.org/one").moduleRecord)
        assertTrue(rows.getValue("example.org/one").manifestRecord)
        assertTrue(rows.getValue("example.org/two").indirect)
        assertFalse(rows.getValue("example.org/two").moduleRecord)
        assertTrue(rows.getValue("example.org/two").manifestRecord)
        assertFalse(rows.getValue("example.org/three").moduleRecord)
        assertFalse(rows.getValue("example.org/three").manifestRecord)
        assertEquals(3, rows.size)
        assertFalse(report.toString().contains(hash))
    }

    @Test fun missingSumIsNotClaimedVerifiedAndUnsupportedInputFailsClosed() {
        put("go.mod", mod)
        val report = GoChecksumInventory.inspect(temp.root)
        assertTrue(report.available)
        assertTrue(report.rows.none { it.moduleRecord || it.manifestRecord })
        put("go.mod", mod + "\nreplace example.org/one => ../local")
        assertFalse(GoChecksumInventory.inspect(temp.root).available)
        put("go.mod", mod + "\nrequire example.org/one v1.2.4")
        assertFalse(GoChecksumInventory.inspect(temp.root).available)
        put("go.mod", mod)
        put("go.sum", "example.org/one v1.2.3 invalid")
        assertFalse(GoChecksumInventory.inspect(temp.root).available)
        put("go.sum", "example.org/one v1.2.3 $hash\nexample.org/one v1.2.3 h1:" + "B".repeat(43) + "=")
        assertFalse(GoChecksumInventory.inspect(temp.root).available)
        put("go.sum", " ".repeat(2 * 1024 * 1024 + 1))
        assertFalse(GoChecksumInventory.inspect(temp.root).available)
    }

    @Test fun symlinkedSumIsRejected() {
        put("go.mod", mod)
        val outside = put("not-the-sum", "example.org/one v1.2.3 $hash")
        Files.createSymbolicLink(File(temp.root, "go.sum").toPath(), outside.toPath())
        assertFalse(GoChecksumInventory.inspect(temp.root).available)
    }
}
