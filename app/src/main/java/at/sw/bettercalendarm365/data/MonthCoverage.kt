package at.sw.bettercalendarm365.data

import java.time.LocalDate

/** Subtract regular sync coverage and the last successful viewport fetch using exclusive end dates. */
internal fun missingMonthRanges(window: DateWindow, state: SyncState?, previous: DateWindow?): List<DateWindow> {
    val regular = state?.windowStart?.let { start ->
        state.windowEnd?.let { window.copy(first = LocalDate.parse(start), until = LocalDate.parse(it)) }
    }
    var cursor = window.first
    return buildList {
        for (covered in listOfNotNull(regular, previous).sortedBy { it.first }) {
            if (covered.until <= cursor || covered.first >= window.until) continue
            if (cursor < covered.first) add(window.copy(first = cursor, until = covered.first))
            cursor = maxOf(cursor, covered.until)
        }
        if (cursor < window.until) add(window.copy(first = cursor))
    }
}
