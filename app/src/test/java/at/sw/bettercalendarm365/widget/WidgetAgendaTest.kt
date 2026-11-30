package at.sw.bettercalendarm365.widget

import at.sw.bettercalendarm365.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class WidgetAgendaTest {
    private val today = LocalDate.parse("2026-03-29")
    private val zone = ZoneId.of("Europe/Vienna")
    private val window = DateWindow(today, today.plusDays(3), zone)
    private fun row(name: String, from: String, until: String): Entry {
        fun millis(value: String) = LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()
        return Entry(Event("a", "c", name, millis(from), millis(until), subject = name), "Team", null, "Lab")
    }
    @Test fun agendaStartsAtTodayAndSplitsAtLocalMidnight() {
        val morning = row("Morning", "2026-03-29T09:00", "2026-03-29T10:00")
        val overnight = row("Night", "2026-03-29T23:00", "2026-03-30T01:00")
        val all = morning.copy(event = morning.event.copy(subject = "All", isAllDay = true,
            allDayStartDate = "2026-03-28", allDayEndDate = "2026-03-30"))
        val yesterday = row("Past", "2026-03-28T23:00", "2026-03-29T00:00")
        val point = row("Point", "2026-03-31T00:00", "2026-03-31T00:00")
        for ((rows, expected) in listOf(emptyList<Entry>() to emptyList(), listOf(yesterday) to emptyList(),
            listOf(point, overnight, morning, all, yesterday) to listOf(listOf("All", "Morning", "Night"), listOf("Night"), listOf("Point")))) {
            assertEquals(expected, widgetDays(rows, window).values.map { it.map { row -> row.event.subject } })
        }
        assertEquals(listOf(today, today.plusDays(1)), widgetDays(listOf(overnight), window).keys.toList())
    }
}
