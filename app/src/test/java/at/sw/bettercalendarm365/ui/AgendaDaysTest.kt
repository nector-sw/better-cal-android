package at.sw.bettercalendarm365.ui

import at.sw.bettercalendarm365.data.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AgendaDaysTest {
    private val today = LocalDate.of(2026, 11, 30)
    private val zone = ZoneId.of("Europe/Vienna")
    private val now = today.atTime(10, 0).atZone(zone)
    private val window = DateWindow(today, today.plusDays(3), zone)

    private fun row(id: String, start: Long, end: Long, allDay: Boolean = false): Entry {
        fun millis(hours: Long) = today.atStartOfDay(zone).plusHours(hours).toInstant().toEpochMilli()
        return Entry(Event("a", "c", id, millis(start), millis(end), isAllDay = allDay), "", null, "")
    }

    @Test fun eachEventAppearsOnceOnItsFirstVisibleDay() {
        val carried = row("carried", -15, 60)
        val rows = listOf(row("future", 72, 96), row("ended", -24, 0), row("later", 11, 12),
            row("point", 24, 24), row("today", 9, 11), row("days", 24, 72, true), carried)
        val days = agendaDays(rows, window)
        assertEquals(listOf(today, today.plusDays(1)), days.keys.toList())
        val expected = listOf(
            Triple("carried", today.plusDays(2), true),
            Triple("today", null, true), Triple("later", null, false),
            Triple("days", today.plusDays(2), false), Triple("point", null, false),
        )
        assertEquals(expected, days.flatMap { (day, items) ->
            items.map { Triple(it.entry.event.eventId, it.through, it.isRunning(day, now, zone)) }
        })
    }

    @Test fun timedBoundariesAndFirstDayOrdering() {
        val allDay = row("day", 0, 24, true)
        val travel = row("trip", -10, 11)
        val items = agendaDays(listOf(allDay, travel, row("finished", 8, 10)), window).getValue(today)
        assertEquals(listOf("trip", "day", "finished"), items.map { it.entry.event.eventId })
        assertFalse(items[0].isRunning(today, now.plusHours(1), zone))
        assertNull(items[1].through)
        assertFalse(items[2].isRunning(today, now, zone))
    }
}
