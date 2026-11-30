package at.sw.bettercalendarm365.ui

import at.sw.bettercalendarm365.data.Entry
import at.sw.bettercalendarm365.data.Event
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class GridLayoutTest {
    private val first = LocalDate.parse("2026-11-30")
    private val zone = ZoneId.of("Europe/Vienna")
    private fun entry(id: String, from: Int, to: Int, allDay: Boolean = false): Entry {
        fun instant(hour: Int) = first.atStartOfDay(zone).plusHours(hour.toLong()).toInstant().toEpochMilli()
        return Entry(Event("a", "c", id, instant(from), instant(to), subject = id, isAllDay = allDay),
            "Team", null, "Lab")
    }

    @Test fun stripClipsSpansAndPacksOnlyStripEventsForEachRange() {
        val long = entry("long", -2, 75)
        val one = entry("one", 0, 24, true)
        val night = entry("night", 22, 26)
        val rows = listOf(one, night, long)
        for ((length, expected) in listOf(
            1 to BarRow(listOf(BarSegment(long, 0, 0, true, true, 0), BarSegment(one, 0, 0, false, false, 1)), 2),
            3 to BarRow(listOf(BarSegment(long, 0, 2, true, true, 0), BarSegment(one, 0, 0, false, false, 1)), 2),
            7 to BarRow(listOf(BarSegment(long, 0, 3, true, false, 0), BarSegment(one, 0, 0, false, false, 1)), 2)
        )) {
            assertEquals(expected, gridStripRow(rows, List(length) { first.plusDays(it.toLong()) }, zone))
        }
    }

    @Test fun slotsKeepBothShortPiecesAndExcludeStripEventsOnEveryDay() {
        val night = entry("night", 22, 26)
        val rows = listOf(night, entry("ends at midnight", 23, 24), entry("all", 0, 24, true),
            entry("exactly 24 hours", 6, 30), entry("three days", 10, 59))
        for ((offset, expected) in listOf(
            0L to listOf(Triple("night", 1320, 1440), Triple("ends at midnight", 1380, 1440)),
            1L to listOf(Triple("night", 0, 120)),
            2L to emptyList()
        )) {
            assertEquals(expected, slots(rows, first.plusDays(offset), zone).map { Triple(it.entry.event.subject, it.start, it.end) })
        }
    }

    @Test fun labelsDescribeThePieceOnTheVisibleDay() {
        for ((row, offset, expected) in listOf(
            Triple(entry("same", 11, 12), 0L, "11:00"),
            Triple(entry("night", 22, 26), 0L, "22:00"),
            Triple(entry("night", 22, 26), 1L, "bis 02:00"),
            Triple(entry("long", 22, 50), 1L, "Fortsetzung")
        )) {
            assertEquals(expected, slotTimeLabel(row, first.plusDays(offset), zone, "bis %1\$s", "Fortsetzung"))
        }
    }
}
