package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class ReleaseLabHistoryTest {
    private val record = ReleaseLabHistory.Record(10, "app/build/outputs/测试.apk", "a".repeat(64), 99,
        "dev.example", "1.0-alpha", 123)

    @Test fun recordsRoundTripAndRetainUserDeclaredOutcome() {
        val report = record.copy(atMs = 20, check = ReleaseLabHistory.Check.DEX, outcome = ReleaseLabHistory.Outcome.PASS)
        val history = ReleaseLabHistory.add(listOf(record), report)
        assertEquals(listOf(report, record), ReleaseLabHistory.decode(ReleaseLabHistory.encode(history)))
        val changedBytes = record.copy(atMs = 30, digest = "b".repeat(64))
        assertEquals(listOf(changedBytes, report, record), ReleaseLabHistory.add(history, changedBytes))
        val reinspection = record.copy(atMs = 40)
        assertEquals(listOf(reinspection, report), ReleaseLabHistory.add(history, reinspection))
    }

    @Test fun rejectsInvalidRecordsAndCapsHistory() {
        assertTrue(runCatching { ReleaseLabHistory.add(emptyList(), record.copy(path = "../outside.apk")) }.isFailure)
        assertTrue(runCatching { ReleaseLabHistory.add(emptyList(), record.copy(digest = "not a hash")) }.isFailure)
        assertTrue(runCatching { ReleaseLabHistory.add(emptyList(), record.copy(check = ReleaseLabHistory.Check.PHONE)) }.isFailure)
        assertEquals(listOf(record), ReleaseLabHistory.decode("broken record\n" + ReleaseLabHistory.encode(listOf(record))))
        var history = emptyList<ReleaseLabHistory.Record>()
        repeat(100) {
            history = ReleaseLabHistory.add(history, record.copy(atMs = it + 1L,
                check = ReleaseLabHistory.Check.INSTALL, outcome = ReleaseLabHistory.Outcome.BLOCKED))
        }
        assertEquals(ReleaseLabHistory.MAX_RECORDS, history.size)
        assertEquals(100L, history.first().atMs)
        assertEquals(history, ReleaseLabHistory.decode(ReleaseLabHistory.encode(history)))
    }

    @Test fun preservesSignerFingerprintsForLineageComparison() {
        val first = "1".repeat(64)
        val second = "2".repeat(64)
        // use only valid sha-256 fingerprints as signers (the "valid" check requires all signers match the sha regex)
        val signed = record.copy(signers = listOf(first, second))
        val encoded = ReleaseLabHistory.encode(listOf(signed))
        val decoded = ReleaseLabHistory.decode(encoded).single()
        assertEquals(listOf(first, second), decoded.signers)
        // each record's signer set is preserved separately
        val sets = ReleaseLabHistory.previousSigners(listOf(record, decoded), "dev.example")
        assertEquals(2, sets.size)
        assertEquals(record.digest, sets.first().digest)
        @Suppress("UNCHECKED_CAST")
        assertEquals(listOf< String >(), sets.first().signers)  // record has no signers
        assertEquals(decoded.digest, sets.last().digest)
        assertEquals(listOf(first, second), sets.last().signers)
        // filtering by a different package ID returns empty
        assertTrue(ReleaseLabHistory.previousSigners(listOf(record, decoded), "dev.other").isEmpty())
        // filtering by the record's own digest excludes it
        assertTrue(ReleaseLabHistory.previousSigners(listOf(record, signed), "dev.example", record.digest).isEmpty())
        // regression: two records with different signers and digests are both preserved
        val third = "3".repeat(64)
        val fourth = "4".repeat(64)
        val rec3 = record.copy(digest = third, signers = listOf(third))
        val rec4 = record.copy(digest = fourth, signers = listOf(fourth))
        val multiSets = ReleaseLabHistory.previousSigners(listOf(rec3, rec4), null)
        assertEquals(2, multiSets.size)
        assertEquals(third, multiSets.first().digest)
        assertEquals(listOf(third), multiSets.first().signers)
        assertEquals(fourth, multiSets.last().digest)
        assertEquals(listOf(fourth), multiSets.last().signers)
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), signed.copy(signers = listOf("not-a-hex-fingerprint")))
        }.isFailure)
    }
}
