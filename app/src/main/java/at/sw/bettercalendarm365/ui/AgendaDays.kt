package at.sw.bettercalendarm365.ui

import android.text.format.DateFormat
import at.sw.bettercalendarm365.data.DateWindow
import at.sw.bettercalendarm365.data.Entry
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class AgendaItem(val entry: Entry, val carried: Boolean, val through: LocalDate?) {
    fun isRunning(day: LocalDate, now: ZonedDateTime, zone: ZoneId): Boolean {
        if (day != now.withZoneSameInstant(zone).toLocalDate()) return carried
        return entry.event.start(zone) <= now && now < entry.event.end(zone)
    }
}

internal fun agendaDays(rows: List<Entry>, window: DateWindow): Map<LocalDate, List<AgendaItem>> {
    val days = sortedMapOf<LocalDate, MutableList<AgendaItem>>()
    for (row in rows) {
        val (first, last) = daySpan(row, window.zone)
        val day = maxOf(first, window.first)
        if (day > last || day >= window.until) continue
        days.getOrPut(day) { mutableListOf() }.add(AgendaItem(row, first < day, last.takeIf { it > first }))
    }
    val order = compareByDescending<AgendaItem> { it.carried }.thenByDescending { it.entry.event.isAllDay }
        .thenBy { it.entry.event.start(window.zone) }.thenBy { it.entry.event.subject }
    days.values.forEach { it.sortWith(order) }
    return days
}

internal fun agendaDate(date: LocalDate, locale: Locale): String =
    date.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEMMMd"), locale))
