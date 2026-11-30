package at.sw.bettercalendarm365.ui

import at.sw.bettercalendarm365.data.Entry
import at.sw.bettercalendarm365.data.Event
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiDayLayoutTest {
    private val zone = ZoneId.of("Europe/Vienna")
    private val monday = LocalDate.parse("2026-11-23")
    private val twoWeeks = (0L until 14L).map { monday.plusDays(it) }

    private fun timed(id: String, from: String, to: String) = Entry(Event("a", "c", id,
        LocalDateTime.parse(from).atZone(zone).toInstant().toEpochMilli(),
        LocalDateTime.parse(to).atZone(zone).toInstant().toEpochMilli(), subject = id), "Kalender", null, "Konto")

    private fun allDay(id: String, from: String, until: String) = Entry(Event("a", "c", id,
        LocalDate.parse(from).atStartOfDay(zone).toInstant().toEpochMilli(),
        LocalDate.parse(until).atStartOfDay(zone).toInstant().toEpochMilli(), subject = id, isAllDay = true,
        allDayStartDate = from, allDayEndDate = until), "Kalender", null, "Konto")

    @Test fun spansTreatMidnightEndsAsExclusive() {
        val cases = listOf(
            allDay("a", "2026-11-30", "2026-12-01") to ("2026-11-30" to "2026-11-30"),
            allDay("b", "2026-11-30", "2026-12-03") to ("2026-11-30" to "2026-12-02"),
            timed("c", "2026-11-30T22:00", "2026-12-01T00:00") to ("2026-11-30" to "2026-11-30"),
            timed("d", "2026-11-30T22:00", "2026-12-01T02:00") to ("2026-11-30" to "2026-12-01"),
            timed("e", "2026-11-30T10:00", "2026-11-30T10:00") to ("2026-11-30" to "2026-11-30"),
        )
        for ((entry, expected) in cases) {
            assertEquals(entry.event.subject, LocalDate.parse(expected.first) to LocalDate.parse(expected.second), daySpan(entry, zone))
        }
    }

    @Test fun gridBarsAreAllDaySpansOrAtLeastOneDayLong() {
        assertFalse(isGridBar(allDay("one", "2026-11-30", "2026-12-01"), zone))
        assertTrue(isGridBar(allDay("three", "2026-11-30", "2026-12-03"), zone))
        assertFalse(isGridBar(timed("night", "2026-11-30T22:00", "2026-12-01T02:00"), zone))
        assertTrue(isMultiDay(timed("night", "2026-11-30T22:00", "2026-12-01T02:00"), zone))
        assertTrue(isGridBar(timed("trip", "2026-11-30T09:00", "2026-12-02T17:00"), zone))
    }

    @Test fun barsAreCutPerWeekWithStableReusedLanes() {
        val rows = barRows(listOf(
            allDay("messe", "2026-11-27", "2026-12-03"),   // Fri wk1 -> Wed wk2, wraps
            allDay("urlaub", "2026-11-23", "2026-11-26"),  // Mon-Wed wk1
            allDay("kurz", "2026-11-26", "2026-11-28"),    // Thu-Fri wk1, lane 0 reused after urlaub
            timed("trip", "2026-12-01T09:00", "2026-12-04T12:00"),
        ), twoWeeks, zone)
        fun row(i: Int) = rows[i].segments.map { listOf(it.entry.event.subject, it.from, it.to, it.before, it.after, it.lane) }
        assertEquals(listOf(
            listOf("urlaub", 0, 2, false, false, 0),
            listOf("kurz", 3, 4, false, false, 0),
            listOf("messe", 4, 6, false, true, 1),
        ), row(0))
        assertEquals(2, rows[0].lanes)
        assertEquals(listOf(
            listOf("messe", 0, 2, true, false, 0),
            listOf("trip", 1, 4, false, false, 1),
        ), row(1))
        assertEquals(2, rows[1].lanes)
    }

    @Test fun rowLengthFollowsTheVisibleDays() {
        val days = (0L until 3L).map { monday.plusDays(it) }
        val rows = barRows(listOf(allDay("lang", "2026-11-20", "2026-11-30")), days, zone, rowLength = 3)
        assertEquals(listOf(BarSegment(rows[0].segments[0].entry, 0, 2, true, true, 0)), rows[0].segments)
    }
}
