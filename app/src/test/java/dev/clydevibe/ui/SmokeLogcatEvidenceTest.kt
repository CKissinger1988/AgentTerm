package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class SmokeLogcatEvidenceTest {
    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun commandOutput(logcatPath: String, logcatDigest: String) =
        "Smoke logcat: $logcatPath\r\nSmoke evidence logcat SHA-256: $logcatDigest\r\n"

    @Test fun passesWhenPathAndDigestMatchSavedFile() {
        val bytes = "--------- beginning of main\nI Test: line\n".toByteArray()
        val logDigest = digest(bytes)
        val dir = Files.createTempDirectory("smoke-logcat").toFile()
        val logcat = File(dir, "run_smoke_logcat.log").apply { writeBytes(bytes) }
        val relative = ".clydevibe/device-tests/run_smoke_logcat.log"
        val evaluation = SmokeLogcatEvidence.evaluate(
            commandOutput(logcat.absolutePath, logDigest), logcat, relative,
        )
        assertNotNull(evaluation)
        assertTrue(evaluation!!.verified)
    }

    @Test fun absentWhenNoLogcatLines() {
        assertNull(SmokeLogcatEvidence.evaluate("Smoke report: /tmp/a.log", null, null))
    }

    @Test fun failsWhenDigestMismatchesFile() {
        val dir = Files.createTempDirectory("smoke-logcat-mismatch").toFile()
        val logcat = File(dir, "run.log").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val evaluation = SmokeLogcatEvidence.evaluate(
            commandOutput(logcat.absolutePath, "b".repeat(64)), logcat, ".clydevibe/device-tests/run.log",
        )
        assertNotNull(evaluation)
        assertFalse(evaluation!!.verified)
    }

    @Test fun failsWhenDuplicatePathsAreEmitted() {
        val output = commandOutput("/tmp/a.log", "b".repeat(64)) + "Smoke logcat: /tmp/b.log\r\n"
        assertEquals(2, SmokeLogcatEvidence.parseLogcatPaths(output).size)
        assertFalse(SmokeLogcatEvidence.evaluate(output, null, ".clydevibe/device-tests/a.log")!!.verified)
    }

    @Test fun blockedWhenLogcatFileIsSymlink() {
        val dir = Files.createTempDirectory("smoke-logcat-link").toFile()
        val target = File(dir, "run.log").apply { writeBytes(byteArrayOf(4, 5)) }
        val link = File(dir, "linked.log")
        runCatching { Files.createSymbolicLink(link.toPath(), target.toPath()) }.getOrElse { return }
        val logDigest = digest(byteArrayOf(4, 5))
        assertFalse(
            SmokeLogcatEvidence.evaluate(
                commandOutput(link.absolutePath, logDigest), link, ".clydevibe/device-tests/linked.log",
            )!!.verified,
        )
    }

    @Test fun rejectsOversizedLogcatFile() {
        val dir = Files.createTempDirectory("smoke-logcat-big").toFile()
        val logcat = File(dir, "big.log")
        val oversized = ByteArray((SmokeLogcatEvidence.MAX_LOGCAT_BYTES + 1).toInt()) { 1 }
        logcat.writeBytes(oversized)
        val logDigest = digest(oversized)
        assertFalse(
            SmokeLogcatEvidence.evaluate(
                commandOutput(logcat.absolutePath, logDigest), logcat, ".clydevibe/device-tests/big.log",
            )!!.verified,
        )
    }
}