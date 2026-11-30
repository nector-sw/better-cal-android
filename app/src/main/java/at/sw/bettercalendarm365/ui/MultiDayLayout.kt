package at.sw.bettercalendarm365.ui

import at.sw.bettercalendarm365.data.Entry
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

// Port of the add-on's eventDaySpan / isMultiDay / multiDayWeeks (calendar.js).

/** First and last calendar day an event covers. An end exactly at midnight is exclusive. */
internal fun daySpan(entry: Entry, zone: ZoneId): Pair<LocalDate, LocalDate> {
    val start = entry.event.start(zone)
    val end = entry.event.end(zone)
    val last = if (end > start) end.minusNanos(1) else start
    return start.toLocalDate() to last.toLocalDate()
}

/** Covers more than one calendar day (includes short overnight events, as in the add-on). */
internal fun isMultiDay(entry: Entry, zone: ZoneId): Boolean = daySpan(entry, zone).let { it.second > it.first }

/**
 * Drawn as a continuous bar in time grids (all-day strip): all-day events over several days and timed
 * events of 24 hours or more. Shorter overnight events stay split in the hour grid.
 */
internal fun isGridBar(entry: Entry, zone: ZoneId): Boolean = isMultiDay(entry, zone) &&
    (entry.event.isAllDay || Duration.between(entry.event.start(zone), entry.event.end(zone)) >= Duration.ofHours(24))

/** One piece of a bar inside a row of days: columns [from, to], continues before/after the row, lane. */
internal data class BarSegment(val entry: Entry, val from: Int, val to: Int, val before: Boolean, val after: Boolean, val lane: Int)

internal data class BarRow(val segments: List<BarSegment>, val lanes: Int)

/**
 * Cuts [bars] into one piece per row of [rowLength] consecutive [days] (whole weeks for month view, the
 * visible days for week/day strips). Sorted by start column, longer first, then start and subject;
 * overlapping pieces get different lanes and a lane is reused as soon as it is free again.
 */
internal fun barRows(bars: List<Entry>, days: List<LocalDate>, zone: ZoneId, rowLength: Int = 7): List<BarRow> {
    require(rowLength > 0)
    val spans = bars.map { it to daySpan(it, zone) }
    return days.chunked(rowLength).map { row ->
        val segments = spans.mapNotNull { (entry, span) ->
            val covered = row.indices.filter { row[it] >= span.first && row[it] <= span.second }
            if (covered.isEmpty()) null
            else BarSegment(entry, covered.first(), covered.last(), row[covered.first()] > span.first, row[covered.last()] < span.second, 0)
        }.sortedWith(compareBy<BarSegment> { it.from }.thenByDescending { it.to - it.from }
            .thenBy { it.entry.event.start(zone) }.thenBy { it.entry.event.subject })
        val laneEnds = mutableListOf<Int>()
        val placed = segments.map { segment ->
            var lane = laneEnds.indexOfFirst { it < segment.from }
            if (lane < 0) { lane = laneEnds.size; laneEnds.add(segment.to) } else laneEnds[lane] = segment.to
            segment.copy(lane = lane)
        }
        BarRow(placed, laneEnds.size)
    }
}
