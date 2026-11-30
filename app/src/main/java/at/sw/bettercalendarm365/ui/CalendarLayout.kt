package at.sw.bettercalendarm365.ui

import at.sw.bettercalendarm365.data.*
import java.time.*
import java.time.temporal.WeekFields
import java.util.Locale

enum class CalendarView { Agenda, Day, Week, Month }

internal fun weekStart(day: LocalDate, locale: Locale): LocalDate {
    val first = if (locale.language == "de") DayOfWeek.MONDAY else WeekFields.of(locale).firstDayOfWeek
    return day.minusDays(Math.floorMod(day.dayOfWeek.value - first.value, 7).toLong())
}

internal fun onDay(rows: List<Entry>, day: LocalDate, zone: ZoneId): List<Entry> {
    val start = day.atStartOfDay(zone)
    val end = day.plusDays(1).atStartOfDay(zone)
    return rows.filter {
        val from = it.event.start(zone)
        from < end && (it.event.end(zone) > start || from == start)
    }.sortedWith(compareByDescending<Entry> { it.event.isAllDay }.thenBy { it.event.start(zone) }.thenBy { it.event.subject })
}

internal data class Slot(val entry: Entry, val start: Int, val end: Int, val lane: Int, val lanes: Int)

// Reuse each lane when its previous event ends. All members of a connected group share its peak width.
internal fun slots(rows: List<Entry>, day: LocalDate, zone: ZoneId): List<Slot> {
    val result = mutableListOf<Slot>()
    val group = mutableListOf<Slot>()
    val ends = mutableListOf<Int>()
    fun flush() {
        group.mapTo(result) { it.copy(lanes = ends.size) }
        ends.clear()
        group.clear()
    }
    for (entry in onDay(rows, day, zone).filterNot { it.event.isAllDay || isGridBar(it, zone) }) {
        val from = entry.event.start(zone)
        val to = entry.event.end(zone)
        val start = if (from.toLocalDate() < day) 0 else from.toLocalTime().toSecondOfDay() / 60
        val stop = if (to.toLocalDate() > day) 1440 else (to.toLocalTime().toSecondOfDay() + 59) / 60
        val end = stop.coerceAtLeast(start + 1)
        if (ends.all { it <= start }) flush()
        val lane = ends.indexOfFirst { it <= start }.let { if (it < 0) ends.size else it }
        if (lane == ends.size) ends.add(end) else ends[lane] = end
        group.add(Slot(entry, start, end, lane, 1))
    }
    flush()
    return result
}
