package dev.clydevibe.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalSpeechSupportTest {
    @Test fun redactsCommonCredentialsBeforeSpeaking() {
        val summary = TerminalSpeechSupport.summarize(
            "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9\n" +
                "api_key=super-secret-value\n" +
                "sk-12345678901234567890 ghp_123456789012345678901234567890123456"
        )
        assertFalse(summary.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(summary.contains("super-secret-value"))
        assertFalse(summary.contains("sk-12345678901234567890"))
        assertFalse(summary.contains("ghp_123456789012345678901234567890123456"))
        assertTrue(summary.contains("[redacted]"))
    }

    @Test fun limitsSpeechToTenNonEmptyLinesAndOneThousandCharacters() {
        val summary = TerminalSpeechSupport.summarize((1..20).joinToString("\n") { "line-$it" })
        assertFalse(summary.contains("line-1."))
        assertTrue(summary.contains("line-20"))
        assertTrue(summary.length <= 1000)
    }

    @Test fun ignoresBlankOutput() {
        assertTrue(TerminalSpeechSupport.summarize(" \n \n ").isBlank())
    }
}
