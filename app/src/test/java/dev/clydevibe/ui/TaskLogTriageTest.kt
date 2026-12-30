package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class TaskLogTriageTest {
    @Test fun capturesBeginningAndEndWithoutUnboundedHistory() {
        val capture = TaskLogTriage.Capture()
        capture.append("e: First.kt:4: Unresolved reference\n")
        repeat(80) { capture.append("x".repeat(1000) + "\n") }
        capture.append("BUILD FAILED\n")
        val log = capture.snapshot()
        assertTrue(log.length <= 60_000)
        assertTrue(log.startsWith("e: First.kt"))
        assertTrue(log.contains("middle omitted"))
        assertTrue(log.endsWith("BUILD FAILED\n"))
        val report = TaskLogTriage.summarize(log)
        assertTrue(report.contains("First.kt"))
        assertTrue(report.contains("BUILD FAILED"))
    }

    @Test fun groupsCluesAndRedactsCredentialsWithoutTreatingThemAsProof() {
        val report = TaskLogTriage.summarize("""
            e: Main.kt:4: Unresolved reference
            Permission denied token=private-token
            AssertionError: expected 1 but was 2
            AssertionError: expected 1 but was 2
            main.c:8:2: error: undeclared identifier
            Caused by: java.lang.IllegalStateException: failed
            BUILD FAILED
        """.trimIndent())
        assertTrue(report.contains("Dependency / resolution"))
        assertTrue(report.contains("Environment / permissions"))
        assertTrue(report.contains("Test assertion / failure"))
        assertTrue(report.contains("Source / compiler diagnostic"))
        assertTrue(report.contains("Exception / cause"))
        assertTrue(report.contains("Build task failure"))
        assertTrue(report.contains("repeated 2 times"))
        assertFalse(report.contains("private-token"))
        assertTrue(report.contains("not a verified root cause"))
        assertTrue(TaskLogTriage.summarize("BUILD SUCCESSFUL\n0 errors").contains("No supported diagnostic"))
    }

    @Test fun redactsIncompletePrivateKeyAndUrlCredentials() {
        val text = DebugAssist.redact("https://user:secret@example.com\n-----BEGIN PRIVATE KEY-----\nsecret-key")
        assertFalse(text.contains("user:secret"))
        assertFalse(text.contains("secret-key"))
    }
}
