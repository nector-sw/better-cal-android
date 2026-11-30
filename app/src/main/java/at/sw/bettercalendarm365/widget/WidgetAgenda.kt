package at.sw.bettercalendarm365.widget

import at.sw.bettercalendarm365.data.DateWindow
import at.sw.bettercalendarm365.data.Entry
import java.time.LocalDate

// Bound the RemoteViews collection sent through Binder, including long recurring/multi-day events.
internal const val MAX_WIDGET_EVENTS = 40

internal fun widgetDays(rows: List<Entry>, window: DateWindow): Map<LocalDate, List<Entry>> {
    val days = sortedMapOf<LocalDate, MutableList<Entry>>()
    for (row in rows.sortedWith(compareByDescending<Entry> { it.event.isAllDay }
        .thenBy { it.event.start(window.zone) }.thenBy { it.event.subject })) {
        val start = row.event.start(window.zone).toLocalDate()
        var day = maxOf(start, window.first)
        val last = minOf(maxOf(start, row.event.end(window.zone).minusNanos(1).toLocalDate()),
            window.until.minusDays(1), day.plusDays(MAX_WIDGET_EVENTS - 1L))
        while (day <= last) {
            days.getOrPut(day) { mutableListOf() }.add(row)
            day = day.plusDays(1)
        }
    }
    var remaining = MAX_WIDGET_EVENTS
    return buildMap {
        for ((day, events) in days) {
            if (remaining == 0) break
            val shown = events.take(remaining)
            put(day, shown)
            remaining -= shown.size
        }
    }
}
