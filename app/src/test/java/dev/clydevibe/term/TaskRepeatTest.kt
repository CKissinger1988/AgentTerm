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
    @Test fun completedOccurrenceAdvancesOnceAndPersistsRule() {
        val entry = TaskInbox.create("Review tests", TaskInbox.Priority.NORMAL, 100)!!
        val scheduled = TaskInbox.changeSchedule(entry, TaskWorkWindow.Schedule(1000), 110)!!
            .copy(repeat = TaskRepeat.Interval.DAILY)
        val completed = TaskInbox.complete(scheduled, 150)!!
        val zone = ZoneId.of("UTC")
        val advanced = TaskRepeat.advance(listOf(completed), 200, zone)
        assertEquals(2, advanced.size)
        assertNull(advanced.first().repeat)
        assertEquals(TaskRepeat.Interval.DAILY, advanced.last().repeat)
        assertEquals(advanced, TaskInbox.decode(TaskInbox.encode(advanced)))
        assertEquals(advanced, TaskRepeat.advance(advanced, 201, zone))
    }
}
