package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GuixLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "guix" }.associate { it.name to it.status }

    private fun channel(name: String, url: String, commit: String? = null) = buildString {
        append("(channel (name '$name) (url \"$url\")")
        if (commit != null) append(" (commit \"$commit\")")
        append(")")
    }

    @Test fun comparesPinnedGuixChannels() {
        put(
            "channels.scm",
            "(list ${channel("match", "https://example.invalid/match.git", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")} " +
                "${channel("diff", "https://example.invalid/diff.git", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")} " +
                "${channel("missing", "https://example.invalid/missing.git")} " +
                "${channel("plain", "https://example.invalid/plain.git")} " +
                "${channel("moved", "https://example.invalid/new.git")})\n",
        )
        put(
            "channels-lock.scm",
            "(list ${channel("match", "https://example.invalid/match.git", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")} " +
                "${channel("diff", "https://example.invalid/diff.git", "cccccccccccccccccccccccccccccccccccccccc")} " +
                "${channel("plain", "https://example.invalid/plain.git", "dddddddddddddddddddddddddddddddddddddddd")} " +
                "${channel("moved", "https://example.invalid/old.git", "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee")} " +
                "${channel("lockonly", "https://example.invalid/lock.git", "ffffffffffffffffffffffffffffffffffffffff")})\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["plain"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["moved"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No guix or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun multilineChannelFormsAndCommentsCompare() {
        put(
            "channels.scm",
            """
            (list (channel
                    (name 'guix)
                    (url "https://codeberg.org/guix/guix")
                    (branch "master")
                    (commit "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                    (introduction
                      (make-channel-introduction
                        "9edb3f66fd807b096b48283debdcddccfea34bad"
                        (openpgp-fingerprint
                          "BBB0 2DDF 2CEA F6A8 0D1D  E643 A2A0 6DF2 A33A 54FA")))))
            """.trimIndent(),
        )
        put(
            "channels-lock.scm",
            """
            (list (channel
                    (name 'guix)
                    ;; pinned for reproducibility
                    (url "https://codeberg.org/guix/guix")
                    (branch "master")
                    (commit
                      "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                    (introduction
                      (make-channel-introduction
                        "9edb3f66fd807b096b48283debdcddccfea34bad"
                        (openpgp-fingerprint
                          "BBB0 2DDF 2CEA F6A8 0D1D  E643 A2A0 6DF2 A33A 54FA")))))
            """.trimIndent(),
        )
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["guix"])
    }

    @Test fun alternateLockNameAndMalformedChannelsFailClosed() {
        put("channels.scm", "(list ${channel("guix", "https://example.invalid/guix")})\n")
        put("channels.locked.scm", "(list ${channel("guix", "https://example.invalid/guix", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")})\n")
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["guix"])

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("channels.scm", "(list ${channel("guix", "https://example.invalid/guix")} ${channel("guix", "https://example.invalid/guix")})\n")
        put("channels-lock.scm", "(list ${channel("guix", "https://example.invalid/guix", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")})\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("guix: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("channels.scm", "(list ${channel("guix", "https://example.invalid/guix")})\n")
        put("channels-lock.scm", "(list ${channel("guix", "https://example.invalid/guix", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")})\n")
        put("channels.locked.scm", "(list ${channel("guix", "https://example.invalid/guix", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")})\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("channels.scm", "(list ${channel("guix", "https://example.invalid/guix")})\n")
        put("real.scm", "(list ${channel("guix", "https://example.invalid/guix", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")})\n")
        Files.createSymbolicLink(File(temp.root, "channels-lock.scm").toPath(), File(temp.root, "real.scm").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
