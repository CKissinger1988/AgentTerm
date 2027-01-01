package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CabalLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Cabal" }.associate { it.name to it.status }

    @Test fun comparesExactProjectConstraints() {
        put(
            "cabal.project",
            """
            packages: .
            constraints: aeson ==2.1.0.0,
                         any.text >=2,
                         bytestring ==0.11.4.0
            -- comment
            """.trimIndent(),
        )
        put(
            "cabal.project.freeze",
            """
            constraints: any.aeson ==2.1.0.0,
                         any.text ==2.1.1,
                         any.bytestring ==0.11.3.1,
                         any.base ==4.17.0.0,
                         QuickCheck +templatehaskell
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["aeson"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["text"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["bytestring"])
        assertFalse(statuses.containsKey("base"))
        assertTrue(report.notes.any { it.contains("does not prove a resolved build plan") })
    }

    @Test fun missingPinAndCaseInsensitiveIdentity() {
        put("cabal.project", "constraints: Aeson ==2.1.0.0, missing-pkg ==1.0\n")
        put("cabal.project.freeze", "constraints: any.aeson ==2.1.0.0\n")
        val statuses = statuses(LockfileConsistencyCheck.inspectAll(temp.root))
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["Aeson"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing-pkg"])
    }

    @Test fun duplicatesSymlinkAndUnsupportedFreezeFailClosed() {
        put("cabal.project", "constraints: aeson ==2.1.0.0, aeson ==2.2.0.0\n")
        put("cabal.project.freeze", "constraints: any.aeson ==2.1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cabal.project", "constraints: aeson ==2.1.0.0\n")
        put("real.freeze", "constraints: any.aeson ==2.1.0.0\n")
        Files.createSymbolicLink(File(temp.root, "cabal.project.freeze").toPath(), File(temp.root, "real.freeze").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cabal.project", "constraints: aeson ==2.1.0.0\n")
        put("cabal.project.freeze", "constraints: any.aeson >=2.1\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun missingProjectAndAbsentFreezeStayQuiet() {
        put("cabal.project.freeze", "constraints: any.aeson ==2.1.0.0\n")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "Cabal" })
        assertTrue(missing.notes.any { it.contains("no cabal.project") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("cabal.project", "constraints: aeson ==2.1.0.0\n")
        val absent = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(absent.rows.none { it.ecosystem == "Cabal" })
    }
}
