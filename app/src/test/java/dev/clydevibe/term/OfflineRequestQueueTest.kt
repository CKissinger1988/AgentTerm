package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class OfflineRequestQueueTest {
    private fun entry(
        createdAtMs: Long = 1_000L,
        source: SessionKind = SessionKind.CODEX,
        destination: SessionKind? = SessionKind.OPENCODE,
        fingerprint: String = "abcd1234",
        state: OfflineRequestQueue.State = OfflineRequestQueue.State.QUEUED,
        lastReviewedAtMs: Long? = null,
    ) = OfflineRequestQueue.Entry(createdAtMs, source, destination, fingerprint, state, lastReviewedAtMs)

    @Test fun roundTripEncodeDecode() {
        val entries = listOf(
            entry(),
            entry(createdAtMs = 2_000L, fingerprint = "face0001", destination = null),
            entry(createdAtMs = 3_000L, fingerprint = "face0002", state = OfflineRequestQueue.State.DISPATCH_REVIEWED, lastReviewedAtMs = 3_500L),
        )
        assertEquals(entries, OfflineRequestQueue.decode(OfflineRequestQueue.encode(entries)))
    }

    @Test fun malformedRowsAreRejectedFailClosed() {
        val valid = entry()
        val encoded = OfflineRequestQueue.encode(listOf(valid))
        val malformed = listOf(
            "bad",
            "1\tSHELL\tOPENCODE\tabcd1234\tQUEUED\t-",
            "0\tCODEX\tOPENCODE\tabcd1234\tQUEUED\t-",
            "-1\tCODEX\tOPENCODE\tabcd1234\tQUEUED\t-",
            "1000\tCODEX\tSHELL\tabcd1234\tQUEUED\t-",
            "1000\tCODEX\tOPENCODE\tnot-hex!\tQUEUED\t-",
            "1000\tCODEX\tOPENCODE\tabcd123\tQUEUED\t-", // too short
            "1000\tCODEX\tOPENCODE\tabcd1234\tQUEUED\t1000", // queued cannot have review time
            "1000\tCODEX\tOPENCODE\tabcd1234\tDISPATCH_REVIEWED\t-", // reviewed needs time
            "1000\tCODEX\tOPENCODE\tabcd1234\tDISPATCH_REVIEWED\t999", // review before create
            "1000\tCODEX\tOPENCODE\tabcd1234\tUNKNOWN\t-",
            "4102444800001\tCODEX\tOPENCODE\tabcd1234\tQUEUED\t-", // beyond epoch bound
            "1000\tCODEX\tOPENCODE\tabcd1234\tQUEUED\t-\textra",
        ).joinToString("\n")
        assertEquals(emptyList<OfflineRequestQueue.Entry>(), OfflineRequestQueue.decode(malformed))
        assertEquals(listOf(valid), OfflineRequestQueue.decode("bad\n$encoded\n0\tCODEX\t-\tabcd1234\tQUEUED\t-"))
    }

    @Test fun capacityIsBounded() {
        var entries = emptyList<OfflineRequestQueue.Entry>()
        for (i in 1..20) {
            entries = OfflineRequestQueue.enqueue(entries, entry(createdAtMs = i.toLong(), fingerprint = "%08x".format(i)))
        }
        assertEquals(OfflineRequestQueue.MAX_ENTRIES, entries.size)
        assertEquals("00000001", entries.first().fingerprint)
        assertEquals("00000010", entries.last().fingerprint)
        // full queue rejects new entry
        val rejected = OfflineRequestQueue.enqueue(entries, entry(createdAtMs = 99L, fingerprint = "ffffffff"))
        assertEquals(entries, rejected)
    }

    @Test fun duplicateFingerprintIsRefused() {
        val first = entry(fingerprint = "abcd1234")
        val queued = OfflineRequestQueue.enqueue(emptyList(), first)
        val dup = OfflineRequestQueue.enqueue(queued, entry(createdAtMs = 2_000L, fingerprint = "abcd1234"))
        assertEquals(queued, dup)
        // decode also drops duplicates
        val decoded = OfflineRequestQueue.decode(OfflineRequestQueue.encode(listOf(first, first.copy(createdAtMs = 2_000L))))
        assertEquals(listOf(first), decoded)
    }

    @Test fun ageCalculationAndFutureClockFailOpen() {
        val entries = listOf(entry(createdAtMs = 1_000L))
        val aged = OfflineRequestQueue.listWithAge(entries, 5_500L)
        assertEquals(1, aged.size)
        assertEquals(4_500L, aged.single().ageMs)
        // clock before creation fails open to zero age, not negative
        assertEquals(0L, OfflineRequestQueue.listWithAge(entries, 500L).single().ageMs)
        assertEquals(0L, OfflineRequestQueue.listWithAge(entries, -1L).single().ageMs)
    }

    @Test fun stateTransitionsAreExplicitAndBounded() {
        val queued = listOf(entry(createdAtMs = 1_000L, fingerprint = "abcd1234"))
        val reviewed = OfflineRequestQueue.markDispatchReviewed(queued, "abcd1234", 2_000L)
        assertEquals(OfflineRequestQueue.State.DISPATCH_REVIEWED, reviewed.single().state)
        assertEquals(2_000L, reviewed.single().lastReviewedAtMs)

        // cannot review with timestamp before creation or invalid
        assertEquals(queued, OfflineRequestQueue.markDispatchReviewed(queued, "abcd1234", 500L))
        assertEquals(queued, OfflineRequestQueue.markDispatchReviewed(queued, "abcd1234", 0L))
        assertEquals(queued, OfflineRequestQueue.markDispatchReviewed(queued, "not-hex!", 2_000L))
        // unknown fingerprint no-ops
        assertEquals(queued, OfflineRequestQueue.markDispatchReviewed(queued, "deadbeef", 2_000L))

        // discard removes only the named entry
        val two = queued + entry(createdAtMs = 2_000L, fingerprint = "deadbeef")
        assertEquals(listOf(queued.single()), OfflineRequestQueue.discard(two, "deadbeef"))
        assertEquals(two, OfflineRequestQueue.discard(two, "not-hex!"))
    }

    @Test fun connectivityReturnNeedsOwnerReviewAndNeverDispatches() {
        val entries = listOf(
            entry(createdAtMs = 1_000L, fingerprint = "aaaa1111", state = OfflineRequestQueue.State.QUEUED),
            entry(createdAtMs = 2_000L, fingerprint = "bbbb2222", state = OfflineRequestQueue.State.DISPATCH_REVIEWED, lastReviewedAtMs = 2_500L),
        )
        val snapshot = entries.map { it.copy() }
        val review = OfflineRequestQueue.reviewNeededOnConnectivity(entries, 10_000L)

        assertFalse(review.canDispatchAutomatically)
        assertEquals(listOf("aaaa1111"), review.needsOwnerReview.map { it.entry.fingerprint })
        assertEquals(listOf("bbbb2222"), review.dispatchReviewed.map { it.entry.fingerprint })
        assertEquals(9_000L, review.needsOwnerReview.single().ageMs)
        assertEquals(8_000L, review.dispatchReviewed.single().ageMs)
        // no mutation/dispatch side effects
        assertEquals(snapshot, entries)
        assertEquals(snapshot, OfflineRequestQueue.decode(OfflineRequestQueue.encode(entries)))
    }

    @Test fun invalidEntriesAreNotEnqueued() {
        val empty = emptyList<OfflineRequestQueue.Entry>()
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(source = SessionKind.SHELL)).isEmpty())
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(destination = SessionKind.SHELL)).isEmpty())
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(createdAtMs = 0L)).isEmpty())
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(createdAtMs = -1L)).isEmpty())
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(fingerprint = "short")).isEmpty())
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(fingerprint = "zzzzzzzz")).isEmpty())
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(state = OfflineRequestQueue.State.DISPATCH_REVIEWED, lastReviewedAtMs = null)).isEmpty())
        assertTrue(OfflineRequestQueue.enqueue(empty, entry(state = OfflineRequestQueue.State.QUEUED, lastReviewedAtMs = 1L)).isEmpty())
    }
    @Test fun canonicalInboxReviewDoesNotInferDeliveryOrAutomaticallyDispatch() {
        val first = TaskInbox.create("Prepare focused test", TaskInbox.Priority.NORMAL, 100L)!!
        val second = TaskInbox.create("Review result", TaskInbox.Priority.NORMAL, 110L)!!
        val preparing = TaskInbox.prepare(second, SessionKind.CODEX, 120L)!!
        val report = OfflineRequestQueue.reviewInbox(listOf(first, preparing), 200L)
        assertEquals(1, report.queued)
        assertEquals(1, report.interruptedOrUnconfirmed)
        assertEquals(0, report.prepared)
        assertEquals(100L, report.oldestQueuedAt)
        assertFalse(report.canDispatchAutomatically)
    }
}
