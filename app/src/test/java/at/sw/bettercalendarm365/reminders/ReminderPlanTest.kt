package at.sw.bettercalendarm365.reminders

import at.sw.bettercalendarm365.data.Event
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ReminderPlanTest {
    private val start = Instant.parse("2026-05-12T10:00:00Z").toEpochMilli()
    private val timed = Event("one", "cal/a", "abc==", start, start + 60 * MINUTE,
        isReminderOn = true, reminderMinutesBeforeStart = 15)
    private val reminder = timed.reminder(ZoneOffset.UTC)!!

    @Test fun timeAndEligibility() {
        for (zone in listOf("America/Los_Angeles", "Europe/Vienna", "Asia/Tokyo").map(ZoneId::of)) {
            assertEquals(start - 15 * MINUTE, timed.reminder(zone)!!.due)
            val allDay = timed.copy(isAllDay = true, allDayStartDate = "2026-05-12", allDayEndDate = "2026-05-13",
                reminderMinutesBeforeStart = 18 * 60)
            assertEquals(LocalDateTime.parse("2026-05-11T06:00").atZone(zone).toInstant().toEpochMilli(),
                allDay.reminder(zone)!!.due)
            assertEquals(allDay.reminder(ZoneOffset.UTC)!!.key, allDay.reminder(zone)!!.key)
        }
        for (skip in listOf(timed.copy(isReminderOn = false), timed.copy(responseStatus = "declined"),
            timed.copy(isCancelled = true), timed.copy(reminderMinutesBeforeStart = -1))) {
            assertNull(skip.reminder(ZoneOffset.UTC))
        }
    }

    private fun plan(now: Long, saved: Map<String, Long> = emptyMap(), fired: Set<String> = emptySet(),
        snoozes: Map<String, Long> = emptyMap(), rearm: Boolean = false) =
        planReminders(listOf(reminder, reminder), now, saved, fired, snoozes, rearm)

    @Test fun horizonAndStableDiff() {
        val due = reminder.due
        assertTrue(plan(due - HORIZON - 1).desired.isEmpty())
        val first = plan(due - HORIZON, mapOf("removed" to due))
        assertEquals(setOf("removed"), first.cancel)
        assertEquals(mapOf(reminder.occurrence to due), first.schedule)
        assertTrue(plan(due - 1, first.desired).schedule.isEmpty())
        assertEquals(first.schedule, plan(due - 1, mapOf(reminder.occurrence to due + 1)).schedule)
        assertEquals(first.schedule, plan(due - 1, first.desired, rearm = true).schedule)
        assertNotEquals(reminder.key, timed.copy(startUtcMillis = start + 1).reminder(ZoneOffset.UTC)!!.key)
        assertNotEquals(reminder.key, timed.copy(reminderMinutesBeforeStart = 5).reminder(ZoneOffset.UTC)!!.key)
    }

    @Test fun catchUpOnceThroughRebootsAndSnooze() {
        for ((delay, count) in listOf(0L to 1, GRACE to 1, GRACE + 1 to 0)) {
            assertEquals(count, plan(reminder.due + delay, rearm = true).deliver.size)
            assertTrue(plan(reminder.due + delay, fired = setOf(reminder.key), rearm = true).deliver.isEmpty())
        }
        val point = reminder.copy(end = reminder.due)
        fun at(now: Long) = planReminders(listOf(point), now, emptyMap(), emptySet(), emptyMap())
        assertEquals(point.due, at(point.due - 1).schedule.values.single())
        assertEquals(listOf(point), at(point.due).deliver)
        assertTrue(at(point.due + 1).deliver.isEmpty())
        val end = reminder.copy(end = reminder.due + MINUTE)
        assertTrue(planReminders(listOf(end), end.end, emptyMap(), emptySet(), emptyMap()).deliver.isEmpty())
        val snooze = mapOf(reminder.key to reminder.due + 5 * MINUTE)
        val fired = setOf(reminder.key)
        assertEquals(snooze.values.single(), plan(reminder.due, fired = fired, snoozes = snooze).schedule.values.single())
        assertEquals(listOf(reminder), plan(snooze.values.single(), fired = fired, snoozes = snooze).deliver)
    }
}
