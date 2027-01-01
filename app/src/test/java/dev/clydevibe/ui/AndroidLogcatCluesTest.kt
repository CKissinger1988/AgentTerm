package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidLogcatCluesTest {
    @Test fun findsFatalRuntimeAnrAndDiedCluesWithLineNumbers() {
        val log = """
            01-01 00:00:01.000 1234 5678 I ActivityManager: Starting app
            01-01 00:00:02.000 1234 5678 E AndroidRuntime: FATAL EXCEPTION: main
            01-01 00:00:03.000 1234 5678 E AndroidRuntime: java.lang.RuntimeException: boom
            01-01 00:00:04.000 1234 5678 E ActivityManager: ANR in com.example.app (com.example.app/.MainActivity)
            01-01 00:00:05.000 1234 5678 I ActivityManager: Process com.example.app (pid 987) has died
            01-01 00:00:06.000 1234 5678 I ActivityManager: Process com.other.app (pid 654) died
        """.trimIndent()
        val result = AndroidLogcatClues.extract(log)
        assertTrue(result.available)
        assertFalse(result.packageFilterChecked)
        assertEquals(
            listOf(
                AndroidLogcatClues.Kind.FATAL,
                AndroidLogcatClues.Kind.RUNTIME,
                AndroidLogcatClues.Kind.ANR,
                AndroidLogcatClues.Kind.DIED,
                AndroidLogcatClues.Kind.DIED,
            ),
            result.clues.map { it.kind },
        )
        assertEquals(listOf(2, 3, 4, 5, 6), result.clues.map { it.lineNumber })
    }

    @Test fun packageFilterKeepsOnlyCluesThatMentionThePackageNearby() {
        val log = """
            line1
            01-01 00:00:02.000 E AndroidRuntime: FATAL EXCEPTION: main
            Caused by: java.lang.NullPointerException in com.example.app
            01-01 00:00:04.000 E ActivityManager: ANR in com.other.app
            01-01 00:00:05.000 I ActivityManager: Process com.other.app (pid 1) died
        """.trimIndent()
        val result = AndroidLogcatClues.extract(log, "com.example.app")
        assertTrue(result.available)
        assertTrue(result.packageFilterChecked)
        assertEquals(1, result.clues.size)
        assertEquals(2, result.clues.single().lineNumber)
        assertEquals(AndroidLogcatClues.Kind.FATAL, result.clues.single().kind)
        val longer = AndroidLogcatClues.extract(
            "E AndroidRuntime: FATAL EXCEPTION: main\nProcess com.example.application died\n",
            "com.example.app",
        )
        assertTrue(longer.clues.isEmpty())
    }

    @Test fun packageFilterStillFindsAMatchAfterTwentyUnrelatedClues() {
        val log = buildString {
            repeat(20) { appendLine("E AndroidRuntime: FATAL EXCEPTION: other-$it") }
            repeat(8) { appendLine("ordinary line $it") }
            appendLine("E AndroidRuntime: FATAL EXCEPTION: main")
            appendLine("Process com.example.app died")
        }
        val result = AndroidLogcatClues.extract(log, "com.example.app")
        assertEquals(listOf(29, 30), result.clues.map { it.lineNumber })
        assertEquals(listOf(AndroidLogcatClues.Kind.FATAL, AndroidLogcatClues.Kind.DIED), result.clues.map { it.kind })
        assertFalse(result.truncated)
    }

    @Test fun invalidPackageFilterFailsClosed() {
        val log = "01-01 E AndroidRuntime: FATAL EXCEPTION: main\n"
        val result = AndroidLogcatClues.extract(log, "not-a-valid-package")
        assertFalse(result.available)
        assertTrue(result.clues.isEmpty())
        assertTrue(AndroidLogcatClues.format(result).contains("invalid"))
    }

    @Test fun redactsSecretsInExcerpts() {
        val token = "github_pat_" + "z".repeat(30)
        val log = "01-01 E AndroidRuntime: FATAL EXCEPTION: main token=$token\n"
        val result = AndroidLogcatClues.extract(log)
        assertTrue(result.available)
        assertEquals(1, result.clues.size)
        assertFalse(result.clues.single().excerpt.contains(token))
        assertTrue(result.clues.single().excerpt.contains("FATAL EXCEPTION"))
    }

    @Test fun skipsLinesThatRedactToOnlyMarkers() {
        val secretLine = "token=${"github_pat_" + "a".repeat(30)}\n"
        val log = secretLine + "01-01 E AndroidRuntime: FATAL EXCEPTION: main\n"
        val result = AndroidLogcatClues.extract(log)
        assertEquals(1, result.clues.size)
        assertEquals(AndroidLogcatClues.Kind.FATAL, result.clues.single().kind)
    }

    @Test fun capsAtTwentyClues() {
        val log = buildString {
            repeat(30) { index ->
                appendLine("line ${index + 1} E AndroidRuntime: FATAL EXCEPTION: thread-$index")
            }
        }
        val result = AndroidLogcatClues.extract(log)
        assertEquals(20, result.clues.size)
        assertTrue(AndroidLogcatClues.format(result).contains("capped at 20"))
    }

    @Test fun oversizedInputIsUnavailable() {
        val oversized = "x".repeat((DeviceTestHistory.MAX_CAPTURE_LOG_BYTES + 1).toInt())
        val result = AndroidLogcatClues.extract(oversized)
        assertFalse(result.available)
        assertTrue(result.clues.isEmpty())
    }

    @Test fun emptyInputIsUnavailable() {
        val result = AndroidLogcatClues.extract("")
        assertFalse(result.available)
    }

    @Test fun clueWindowIncludesClueLineAndNearbyLines() {
        val log = buildString {
            repeat(5) { appendLine("context before $it") }
            appendLine("01-01 E AndroidRuntime: FATAL EXCEPTION: main")
            repeat(5) { appendLine("context after $it") }
        }
        val extraction = AndroidLogcatClues.extract(log)
        val clue = extraction.clues.single()
        val window = AndroidLogcatClues.lineWindow(log, clue.lineNumber, clue.kind)
        assertTrue(window.available)
        val text = window.text.orEmpty()
        assertTrue(text.contains("L${clue.lineNumber}"))
        assertTrue(text.contains("FATAL EXCEPTION"))
        assertTrue(text.contains("context before 4"))
        assertTrue(text.contains("context after 0"))
        assertTrue(text.contains(">L${clue.lineNumber}"))
        assertTrue(text.contains("Saved-capture context for a pattern-matched clue"))
    }

    @Test fun clueWindowAppliesRedaction() {
        val token = "github_pat_" + "z".repeat(30)
        val log = buildString {
            appendLine("before secret token=$token")
            appendLine("01-01 E AndroidRuntime: FATAL EXCEPTION: main")
            appendLine("after")
        }
        val clue = AndroidLogcatClues.extract(log).clues.single()
        val window = AndroidLogcatClues.lineWindow(log, clue.lineNumber, clue.kind)
        assertTrue(window.available)
        assertFalse(window.text.orEmpty().contains(token))
    }

    @Test fun clueWindowOutOfRangeLineFailsClosed() {
        val log = "01-01 E AndroidRuntime: FATAL EXCEPTION: main\n"
        val clue = AndroidLogcatClues.extract(log).clues.single()
        val window = AndroidLogcatClues.lineWindow(log, clue.lineNumber + 99, clue.kind)
        assertFalse(window.available)
        assertTrue(window.detail.orEmpty().contains("no longer present"))
        val invalid = AndroidLogcatClues.lineWindow(log, 0, clue.kind)
        assertFalse(invalid.available)
    }

    @Test fun clueWindowChangedCaptureWithoutClueFailsClosed() {
        val original = "01-01 E AndroidRuntime: FATAL EXCEPTION: main\n"
        val clue = AndroidLogcatClues.extract(original).clues.single()
        val changed = "ordinary line\n"
        val window = AndroidLogcatClues.lineWindow(changed, clue.lineNumber, clue.kind)
        assertFalse(window.available)
        assertTrue(window.detail.orEmpty().contains("no longer present"))
    }

    @Test fun clueWindowUnavailableForOversizedOrEmptyCapture() {
        val empty = AndroidLogcatClues.lineWindow("", 1, AndroidLogcatClues.Kind.FATAL)
        assertFalse(empty.available)
        val oversized = "x".repeat((DeviceTestHistory.MAX_CAPTURE_LOG_BYTES + 1).toInt())
        val big = AndroidLogcatClues.lineWindow(oversized, 1, AndroidLogcatClues.Kind.FATAL)
        assertFalse(big.available)
    }

    @Test fun ordinaryLogsProduceNoClues() {
        val log = """
            01-01 00:00:01.000 I chatty: uid=10123 dev.clydevibe identical 4 lines
            01-01 00:00:02.000 D ConnectivityService: notifyType CALLBACK_CAP_CHANGED
        """.trimIndent()
        val result = AndroidLogcatClues.extract(log)
        assertTrue(result.available)
        assertTrue(result.clues.isEmpty())
        assertTrue(AndroidLogcatClues.format(result).contains("No crash or ANR clues matched"))
        assertTrue(AndroidLogcatClues.format(result).contains("not checked"))
    }
}
