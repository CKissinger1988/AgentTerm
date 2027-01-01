package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import dev.clydevibe.ui.WorkspaceResourceContext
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
    @Test fun resourceContextBoundToRecordingTimeAndLegacyIsUnknown() {
        val sample = WorkspaceResourceContext.Sample(100, 20L, 40L, 10L, 80L, true, 8.0)
        val record = ProviderHealthRecords.Record(SessionKind.CODEX, ProviderHealthRecords.Outcome.CONNECTION_FAILURE, 100, sample)
        assertEquals(listOf(record), ProviderHealthRecords.decode(ProviderHealthRecords.encode(listOf(record))))
        assertTrue(ProviderHealthRecords.append(emptyList(), record.copy(at = 101)).isEmpty())
        val legacy = record.copy(hostResources = null)
        assertEquals(listOf(legacy), ProviderHealthRecords.decode(ProviderHealthRecords.encode(listOf(legacy))))
    }
}
