package dev.clydevibe.term

import java.time.ZonedDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TaskRepeatTest {
    @Test fun calendarDayPreservesLocalTimeAcrossDst() {
        val zone = ZoneId.of("America/New_York")
        val start = ZonedDateTime.of(2027, 3, 13, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val next = TaskRepeat.next(start, TaskRepeat.Interval.DAILY, zone)!!
        assertEquals(23 * 3600000L, next - start)
        assertEquals(9, java.time.Instant.ofEpochMilli(next).atZone(zone).hour)
    }
    @Test fun freshOccurrenceRequiresCompletion() {
        val entry = TaskInbox.create("Review tests", TaskInbox.Priority.NORMAL, 100)!!
        assertNull(TaskRepeat.create(entry, 100, TaskRepeat.Interval.DAILY, ZoneId.of("UTC"), 200))
        val complete = TaskInbox.complete(entry, 150)!!
        val next = TaskRepeat.create(complete, 100, TaskRepeat.Interval.DAILY, ZoneId.of("UTC"), 200)!!
        assertNotEquals(entry.id, next.id)
        assertEquals(TaskInbox.State.QUEUED, next.state)
        assertNull(next.attempt)
    }
}
