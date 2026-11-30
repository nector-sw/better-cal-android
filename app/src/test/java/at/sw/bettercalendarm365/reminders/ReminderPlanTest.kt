package at.sw.bettercalendarm365.reminders

import at.sw.bettercalendarm365.data.Event
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ReminderPlanTest {
    private val start = Instant.parse("2026-05-12T10:00:00Z").toEpochMilli()
    private val timed = Event("one", "cal/a", "abc==", start, start + 60 * MINUTE,
        reminder = 15)
    private val reminder = timed.reminder(ZoneOffset.UTC)!!

    @Test fun timeAndEligibility() {
        for (zone in listOf("America/Los_Angeles", "Europe/Vienna", "Asia/Tokyo").map(ZoneId::of)) {
            assertEquals(start - 15 * MINUTE, timed.reminder(zone)!!.due)
            val allDay = timed.copy(isAllDay = true, allDayStartDate = "2026-05-12", allDayEndDate = "2026-05-13",
                reminder = 18 * 60)
            assertEquals(LocalDateTime.parse("2026-05-11T06:00").atZone(zone).toInstant().toEpochMilli(),
                allDay.reminder(zone)!!.due)
            assertEquals(allDay.reminder(ZoneOffset.UTC)!!.occurrence, allDay.reminder(zone)!!.occurrence)
        }
        for (skip in listOf(timed.copy(reminder = null), timed.copy(responseStatus = "declined"),
            timed.copy(isCancelled = true), timed.copy(reminder = -1))) {
            assertNull(skip.reminder(ZoneOffset.UTC))
        }
    }

    @Test fun onlyOneDeadlineIsArmedAndDeliveryAdvancesTheQueue() {
        val many = (1..700).map { reminder.copy(occurrence = "row$it", due = start + it) }
        fun plan(now: Long) = planReminders(many, now, emptySet(), emptyMap())
        assertNull(plan(start - HORIZON).nextDeadline)
        assertEquals(start + 1, plan(start).nextDeadline)
        assertEquals(many.take(20), plan(start + 20).deliver)
        assertEquals(start + 21, plan(start + 20).nextDeadline)
    }

    @Test fun movedMeetingRemindsAtItsNewDueEvenIfTheOldReminderWasFiredOrSnoozed() {
        val shift = 4 * 60 * MINUTE
        val moved = timed.copy(startUtcMillis = start + shift, endUtcMillis = timed.endUtcMillis + shift)
            .reminder(ZoneOffset.UTC)!!
        for (snoozes in listOf(emptyMap(), mapOf(reminder.key to reminder.due + 5 * MINUTE))) {
            val fired = setOf(reminder.key)
            assertEquals(ReminderPlan(moved.due, emptyList()), planReminders(listOf(moved), reminder.due, fired, snoozes))
            assertEquals(listOf(moved), planReminders(listOf(moved), moved.due, fired, snoozes).deliver)
        }
    }

    @Test fun catchUpOnceThroughRebootsAndSnooze() {
        fun plan(r: Reminder, now: Long, fired: Set<String> = emptySet(), snoozes: Map<String, Long> = emptyMap()) =
            planReminders(listOf(r, r), now, fired, snoozes)
        for (r in listOf(reminder, reminder.copy(offset = 0, end = reminder.due))) {
            for ((delay, count) in listOf(0L to 1, GRACE to 1, GRACE + 1 to 0)) {
                assertEquals(count, plan(r, r.due + delay).deliver.size)
                assertTrue(plan(r, r.due + delay, setOf(r.key)).deliver.isEmpty())
            }
        }
        val ended = reminder.copy(end = reminder.due + MINUTE)
        assertTrue(plan(ended, ended.end).deliver.isEmpty())
        val snooze = mapOf(reminder.key to reminder.due + 5 * MINUTE)
        val fired = setOf(reminder.key)
        assertEquals(snooze.values.single(), plan(reminder, reminder.due, fired, snooze).nextDeadline)
        assertEquals(listOf(reminder), plan(reminder, snooze.values.single(), fired, snooze).deliver)
    }
}
