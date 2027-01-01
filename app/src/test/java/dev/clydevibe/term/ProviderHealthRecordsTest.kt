package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class ProviderHealthRecordsTest {
    @Test fun boundedRoundTripAndRejectShell() {
        val event = ProviderHealthRecords.Record(SessionKind.CODEX, ProviderHealthRecords.Outcome.QUOTA_LIMIT, 1)
        var rows = emptyList<ProviderHealthRecords.Record>()
        repeat(70) { rows = ProviderHealthRecords.append(rows, event.copy(at = it + 1L)) }
        assertEquals(64, rows.size)
        assertEquals(rows, ProviderHealthRecords.decode(ProviderHealthRecords.encode(rows)))
        assertEquals(rows, ProviderHealthRecords.append(rows, event.copy(provider = SessionKind.SHELL)))
        assertTrue(ProviderHealthRecords.decode("invalid").isEmpty())
    }
}
