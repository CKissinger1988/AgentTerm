package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import dev.clydevibe.term.ProviderHealthRecords.Outcome
import dev.clydevibe.term.ProviderHealthRecords.Record
import dev.clydevibe.term.ProviderHealthSummary.State
import org.junit.Assert.*
import org.junit.Test

class ProviderHealthSummaryTest {
    private val provider = SessionKind.CODEX
    private fun record(outcome: Outcome, at: Long, kind: SessionKind = provider) = Record(kind, outcome, at)
    private fun summary(vararg rows: Record) = ProviderHealthSummary.summarize(rows.toList(), provider, 100, 20)

    @Test fun latestTimestampWinsAndRecoveryClearsFailure() {
        val recovery = record(Outcome.RECOVERED, 90)
        val failure = record(Outcome.CONNECTION_FAILURE, 85)
        assertEquals(State.HEALTHY, summary(failure, recovery).state)
        assertEquals(recovery, summary(recovery, failure).latest)
        assertEquals(State.CONNECTION_FAILURE, summary(recovery, failure.copy(at = 95)).state)
    }

    @Test fun outcomesAndFreshnessAreDistinct() {
        assertEquals(State.UNKNOWN, summary().state)
        assertEquals(State.QUOTA_LIMIT, summary(record(Outcome.QUOTA_LIMIT, 80)).state)
        assertEquals(State.AUTH_FAILURE, summary(record(Outcome.AUTH_FAILURE, 99)).state)
        val old = record(Outcome.RECOVERED, 79)
        assertEquals(State.STALE, summary(old).state)
        assertEquals(old, summary(old).latest)
    }

    @Test fun ignoresOtherProvidersInvalidAndFutureAndUsesFirstOnTie() {
        val valid = record(Outcome.RECOVERED, 90)
        assertEquals(State.UNKNOWN, summary(record(Outcome.AUTH_FAILURE, 0),
            record(Outcome.AUTH_FAILURE, 101), record(Outcome.AUTH_FAILURE, 99, SessionKind.SHELL)).state)
        assertEquals(State.HEALTHY, summary(valid, record(Outcome.AUTH_FAILURE, 90)).state)
        assertEquals(State.UNKNOWN, ProviderHealthSummary.summarize(listOf(valid), SessionKind.SHELL, 100, 20).state)
    }

    @Test fun scanIsBounded() {
        val rows = List(ProviderHealthRecords.LIMIT) { record(Outcome.AUTH_FAILURE, 85, SessionKind.SHELL) } +
            record(Outcome.RECOVERED, 90)
        assertEquals(State.UNKNOWN, ProviderHealthSummary.summarize(rows, provider, 100, 20).state)
    }
}
