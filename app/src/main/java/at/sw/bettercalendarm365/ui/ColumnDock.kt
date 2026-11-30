package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*

internal fun initials(name: String) = name.trim().split(Regex("\\s+")).take(2).joinToString("") { it.take(1).uppercase() }

@Composable internal fun ColumnDock(columns: List<ColumnSelection>, calendars: List<CalendarRow>, visible: Set<Long>,
    toggle: (Long) -> Unit, edit: (Long) -> Unit, manage: () -> Unit, add: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp) {
        Row(Modifier.heightIn(min = 52.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                columns.forEach { column ->
                    val members = calendars.filter { it.accountKey to it.id in column.keys }
                    val person = members.singleOrNull()?.takeIf { it.isPerson }
                    val checked = column.column.id in visible
                    Surface(shape = CircleShape, color = if (checked) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp,
                            if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                        Row(Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = { toggle(column.column.id) })
                            .semantics { contentDescription = column.column.name }.heightIn(min = 32.dp).padding(horizontal = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                            members.take(3).forEach { Spacer(Modifier.size(6.dp).background(tint(it.color), CircleShape)) }
                            Text(person?.let { initials(it.name) } ?: column.column.name, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            Box {
                ChromeButton(R.string.edit_column) { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    columns.forEach { col -> DropdownMenuItem({ Text(col.column.name) }, { menu = false; edit(col.column.id) }) }
                    DropdownMenuItem({ Text(stringResource(R.string.manage_columns)) }, { menu = false; manage() })
                    DropdownMenuItem({ Text(stringResource(R.string.add_column)) }, { menu = false; add() })
                }
            }
        }
    }
}
