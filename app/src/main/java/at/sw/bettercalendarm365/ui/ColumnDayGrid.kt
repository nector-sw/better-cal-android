package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import java.util.Locale

internal fun dayColumnWidth(available: Float, count: Int) = maxOf(120f, (available - 53f) / count.coerceAtLeast(1))

@Composable internal fun ColumnDayGrid(columns: List<ColumnSelection>, rows: List<Entry>, day: LocalDate, now: ZonedDateTime,
    focusCalendar: Pair<String, String>? = null, edit: (Long) -> Unit = {}, create: ((LocalDateTime, ColumnSelection) -> Unit)? = null,
    open: (Entry) -> Unit) {
    val groups = remember(rows, columns) { columns.map { c ->
        val keys = c.keys
        rows.filter { it.event.accountId to it.event.calendarId in keys }
    } }
    val horizontal = rememberScrollState()
    val vertical = rememberScrollState(with(LocalDensity.current) { (62.dp * 7).roundToPx() })
    BoxWithConstraints {
        val width = dayColumnWidth(maxWidth.value, columns.size).dp
        val density = LocalDensity.current
        LaunchedEffect(focusCalendar, columns, width) {
            val index = columns.indexOfFirst { focusCalendar != null && focusCalendar in it.keys }
            if (index >= 0) horizontal.scrollTo(with(density) { (width * index).roundToPx() })
        }
        Column {
            Row {
                Spacer(Modifier.width(53.dp))
                Row(Modifier.horizontalScroll(horizontal)) {
                    val editLabel = stringResource(R.string.edit_column)
                    columns.forEach { (column, _) ->
                        Text(column.name + if (column.id > 0) " ▾" else "", Modifier.width(width)
                            .clickable(enabled = column.id > 0, role = Role.Button, onClickLabel = editLabel) { edit(column.id) }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Row(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.grid_all_day), Modifier.width(53.dp), style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(horizontal)) {
                    groups.forEach { group -> Column(Modifier.width(width)) {
                        onDay(group, day, now.zone).filter { it.event.isAllDay }.forEach { Chip(it, Modifier.fillMaxWidth(), open) }
                    } }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxSize().verticalScroll(vertical)) {
                Column(Modifier.width(53.dp)) {
                    repeat(24) { Text("%02d:00".format(Locale.ROOT, it), Modifier.height(62.dp).padding(start = 2.dp),
                        style = MaterialTheme.typography.labelSmall) }
                }
                Row(Modifier.horizontalScroll(horizontal)) {
                    groups.forEachIndexed { index, group ->
                        TimedDay(group, day, now, Modifier.width(width), open, create?.let { start ->
                            { time -> start(time, columns[index]) }
                        })
                    }
                }
            }
        }
    }
}
