package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable internal fun WeekColumnGrid(columns: List<ColumnSelection>, rows: List<Entry>, first: LocalDate, count: Int = 7,
    now: ZonedDateTime, open: (Entry) -> Unit, create: ((LocalDateTime, ColumnSelection) -> Unit)? = null,
    createDay: ((LocalDate) -> Unit)? = null, focusCalendar: Pair<String, String>? = null, edit: ((Long) -> Unit)? = null,
    calendarColors: Map<Pair<String, String>, String?> = emptyMap()) {
    if (columns.isEmpty() || count < 1) return
    val days = remember(first, count) { List(count) { first.plusDays(it.toLong()) } }
    val groups = remember(rows, columns) { columns.map { c ->
        val keys = c.keys
        rows.filter { it.event.accountId to it.event.calendarId in keys }
    } }
    val colors = remember(columns, rows, calendarColors) {
        val byKey = rows.associate { (it.event.accountId to it.event.calendarId) to it.color } + calendarColors
        columns.map { column -> column.keys.take(3).map { byKey[it] } }
    }
    val horizontal = rememberScrollState()
    val density = LocalDensity.current
    val hour = 62.dp
    val gutter = 53.dp
    val vertical = rememberScrollState(with(density) { (hour * 7).roundToPx() })
    val week = count > 1
    val dateFormat = DateTimeFormatter.ofPattern("EEE d", LocalConfiguration.current.locales[0])
    BoxWithConstraints {
        val desired = if (week) maxOf(44.dp, (maxWidth - gutter) / (count * columns.size))
            else dayColumnWidth(maxWidth.value, columns.size).dp
        // Round once so a span of N subcolumns lines up with N independently measured cells.
        val width = with(density) { desired.roundToPx().toDp() }
        val dayWidth = width * columns.size
        LaunchedEffect(focusCalendar, columns, width) {
            val index = columns.indexOfFirst { focusCalendar != null && focusCalendar in it.keys }
            if (index >= 0) horizontal.scrollTo(with(density) { (width * index).roundToPx() })
        }
        Column {
            Row {
                Spacer(Modifier.width(gutter))
                Row(Modifier.horizontalScroll(horizontal)) {
                    for (day in days) Column(Modifier.width(dayWidth)) {
                        if (week) Text(day.format(dateFormat), Modifier.fillMaxWidth().dayHold(day, createDay)
                            .padding(horizontal = 4.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall,
                            color = if (day == now.toLocalDate()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Row {
                            columns.forEachIndexed { index, selection ->
                                ColumnHeader(selection.column, width, colors[index], week, edit)
                            }
                        }
                    }
                }
            }
            Column(Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState())) {
                if (week) {
                    GridStripLabel(stringResource(R.string.grid_all_day))
                    columns.forEachIndexed { index, selection -> key(selection.column.id) {
                        Row {
                            GridStripLabel(selection.column.name)
                            Row(Modifier.horizontalScroll(horizontal)) {
                                AllDayStrip(groups[index], days, now.zone, Modifier.width(dayWidth * count), open)
                            }
                        }
                    } }
                } else Row {
                    GridStripLabel(stringResource(R.string.grid_all_day))
                    Row(Modifier.horizontalScroll(horizontal)) {
                        columns.forEachIndexed { index, selection -> key(selection.column.id) {
                            AllDayStrip(groups[index], days, now.zone, Modifier.width(width), open)
                        } }
                    }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxSize().verticalScroll(vertical)) {
                Column(Modifier.width(gutter)) {
                    repeat(24) { Text("%02d:00".format(Locale.ROOT, it), Modifier.height(hour).padding(start = 2.dp),
                        style = MaterialTheme.typography.labelSmall) }
                }
                Row(Modifier.horizontalScroll(horizontal)) {
                    for (day in days) groups.forEachIndexed { index, group ->
                        TimedDay(group, day, now, Modifier.width(width), open, create?.let { start ->
                            { time -> start(time, columns[index]) }
                        })
                    }
                }
            }
        }
    }
}

@Composable private fun ColumnHeader(column: CalendarColumn, width: Dp, colors: List<String?>, week: Boolean,
    edit: ((Long) -> Unit)?) {
    val editLabel = stringResource(R.string.edit_column)
    val action = if (edit == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = editLabel) { edit(column.id) }
    Row(Modifier.width(width).then(action).padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (week) colors.take(if (width < 64.dp) 1 else 3).forEach {
            Spacer(Modifier.size(5.dp).background(tint(it), CircleShape))
        }
        Text(if (!week && edit != null) column.name + " ▾" else column.name, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = if (week) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge)
    }
}

@Composable private fun GridStripLabel(text: String) {
    Text(text, Modifier.width(53.dp).padding(start = 2.dp), maxLines = 1,
        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
}
