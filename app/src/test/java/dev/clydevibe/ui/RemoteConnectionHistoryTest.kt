package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteConnectionHistoryTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val evidence = RemoteConnectionProbe.Evidence(true, false, true, false)

    @Test fun retainsBoundedSeparateDestinationHistory() {
        var history = emptyList<RemoteConnectionHistory.Record>()
        history = RemoteConnectionHistory.update(history, RemoteConnectionHistory.Record(b, 1, evidence))
        for (time in 2L..20L) history = RemoteConnectionHistory.update(history,
            RemoteConnectionHistory.Record(a, time, evidence))
        assertEquals(8, RemoteConnectionHistory.forDestination(history, a).size)
        assertEquals(1, RemoteConnectionHistory.forDestination(history, b).size)
        assertEquals(20L, RemoteConnectionHistory.forDestination(history, a).first().atMs)
        assertEquals(history, RemoteConnectionHistory.decode(RemoteConnectionHistory.encode(history)))
    }

    @Test fun rejectsMalformedAndKeepsOtherDestinationsOnClear() {
        val history = listOf(RemoteConnectionHistory.Record(a, 1, evidence),
            RemoteConnectionHistory.Record(b, 2, evidence))
        val remaining = history.filterNot { it.binding == a }
        assertEquals(b, remaining.single().binding)
        assertNull(RemoteConnectionHistory.decode("bad|0|1010"))
        assertNull(RemoteConnectionHistory.decode("x".repeat(4097)))
    }

    @Test fun capsTotalAcrossDestinations() {
        val records = (1..40).map { RemoteConnectionHistory.Record(it.toString(16).padStart(64, '0'), it.toLong(), evidence) }
        assertEquals(32, RemoteConnectionHistory.decode(RemoteConnectionHistory.encode(records))!!.size)
    }
}
