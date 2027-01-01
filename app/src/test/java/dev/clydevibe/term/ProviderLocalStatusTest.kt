package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class ProviderLocalStatusTest {
    private val output = """
        CV_PROVIDER_STATUS_1 aarch64
        opencode found - matching-elf
        codex found 1.2.3 launcher
        claude found 1.2.3-beta launcher
        grok missing - unknown
        freebuff found - mismatch
    """.trimIndent()

    @Test fun localMetadataIsParsedWithoutInventingVersionOrAvailability() {
        val result = ProviderLocalStatus.parse(output)!!
        assertEquals("aarch64", result.machine)
        assertNull(result.entries.first { it.kind == SessionKind.OPENCODE }.packageVersion)
        assertEquals("1.2.3", result.entries.first { it.kind == SessionKind.CODEX }.packageVersion)
        assertFalse(result.entries.first { it.kind == SessionKind.GROK }.found)
        assertEquals(ProviderLocalStatus.Architecture.MISMATCH, result.entries.first { it.kind == SessionKind.FREEBUFF }.architecture)
    }

    @Test fun refusesMalformedDuplicateOrIncompleteEvidence() {
        assertNull(ProviderLocalStatus.parse(output + "\nfreebuff found - unknown"))
        assertNull(ProviderLocalStatus.parse(output.replace("grok missing - unknown\n", "")))
        assertNull(ProviderLocalStatus.parse(output.replace("grok missing - unknown", "grok missing 1.0.0 launcher")))
        assertNull(ProviderLocalStatus.parse(output.replace("1.2.3 launcher", "secret launcher")))
    }
}
