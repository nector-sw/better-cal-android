package at.sw.bettercalendarm365.ui

import at.sw.bettercalendarm365.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.util.Locale

class CalendarLayoutTest {
    @Test fun overlappingGroupsShareWidthAndReuseFinishedLanes() {
        val day = LocalDate.parse("2026-05-12")
        val zone = ZoneOffset.UTC
        val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
        for ((times, expected) in listOf(
            listOf(0 to 10, 10 to 20) to listOf(0 to 1, 0 to 1),
            listOf(0 to 60, 5 to 15, 8 to 10, 15 to 22, 62 to 70) to listOf(0 to 3, 1 to 3, 2 to 3, 1 to 3, 0 to 1),
            listOf(-10 to 5, 3 to 15, 15 to 1450) to listOf(0 to 2, 1 to 2, 0 to 1)
        )) {
            val rows = times.mapIndexed { i, (a,b) ->
                Entry(Event("a","c",i.toString(),midnight + 60000L*a,midnight + 60000L*b), "Team",null,"Lab")
            }
            assertEquals(expected, slots(rows.reversed(),day,zone).map { it.lane to it.lanes })
        }
        assertEquals(DayOfWeek.MONDAY, weekStart(day,Locale.GERMAN).dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, weekStart(day,Locale.US).dayOfWeek)
    }
}
