package at.sw.bettercalendarm365.ui

import androidx.compose.runtime.Composable
import at.sw.bettercalendarm365.data.ColumnSelection
import at.sw.bettercalendarm365.data.Entry
import java.time.*

internal fun dayColumnWidth(available: Float, count: Int) = maxOf(120f, (available - 53f) / count.coerceAtLeast(1))

@Composable internal fun ColumnDayGrid(columns: List<ColumnSelection>, rows: List<Entry>, day: LocalDate, now: ZonedDateTime,
    focusCalendar: Pair<String, String>? = null, edit: (Long) -> Unit = {}, create: ((LocalDateTime, ColumnSelection) -> Unit)? = null,
    open: (Entry) -> Unit) {
    WeekColumnGrid(columns, rows, day, 1, now, open, create, focusCalendar = focusCalendar, edit = edit)
}
