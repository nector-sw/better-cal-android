package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.Entry
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

internal fun gridStripRow(entries: List<Entry>, days: List<LocalDate>, zone: ZoneId): BarRow {
    val bars = entries.filter { it.event.isAllDay || isGridBar(it, zone) }
    return barRows(bars, days, zone, rowLength = days.size).single()
}

internal fun slotTimeLabel(entry: Entry, day: LocalDate, zone: ZoneId, until: String, continued: String): String {
    val start = entry.event.start(zone)
    val end = entry.event.end(zone)
    return when {
        day == start.toLocalDate() -> start.format(hourFormat)
        end > day.plusDays(1).atStartOfDay(zone) -> continued
        else -> until.format(Locale.ROOT, end.format(hourFormat))
    }
}

@Composable internal fun AllDayStrip(entries: List<Entry>, days: List<LocalDate>, zone: ZoneId,
    modifier: Modifier, open: (Entry) -> Unit) {
    val row = remember(entries, days, zone) { gridStripRow(entries, days, zone) }
    val lanes = remember(row) { row.segments.groupBy { it.lane } }
    var expanded by rememberSaveable(days.first().toEpochDay(), days.size) { mutableStateOf(false) }
    val visible = if (expanded) row.lanes else minOf(3, row.lanes)
    Column(modifier) {
        repeat(visible) { lane ->
            Row(Modifier.fillMaxWidth()) {
                var next = 0
                for (bar in lanes.getValue(lane)) {
                    if (bar.from > next) Spacer(Modifier.weight((bar.from - next).toFloat()))
                    val background = tint(bar.entry)
                    val ink = barTextColor(background)
                    Row(Modifier.weight((bar.to - bar.from + 1).toFloat()).padding(1.dp)
                        .clip(RoundedCornerShape(4.dp)).background(background)
                        .clickable { open(bar.entry) }.padding(horizontal = 3.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val style = MaterialTheme.typography.labelSmall
                        if (bar.before) Text("‹", color = ink, style = style)
                        Text(title(bar.entry.event), Modifier.weight(1f), color = ink, style = style,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (bar.after) Text("›", color = ink, style = style)
                    }
                    next = bar.to + 1
                }
                if (next < days.size) Spacer(Modifier.weight((days.size - next).toFloat()))
            }
        }
        if (row.lanes > 3) {
            val label = if (expanded) stringResource(R.string.grid_show_fewer)
                else stringResource(R.string.more_events, row.segments.count { it.lane >= 3 })
            Text(label, Modifier.clickable { expanded = !expanded }.padding(3.dp),
                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
        }
    }
}
