package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*

internal val CalendarView.label get() = when (this) {
    CalendarView.Agenda -> R.string.agenda
    CalendarView.Day -> R.string.day
    CalendarView.Week -> R.string.week
    CalendarView.Month -> R.string.month
}

@Composable internal fun AppDrawer(view: CalendarView, sync: String?, online: Boolean, error: Boolean,
    refresh: () -> Unit, switch: (CalendarView) -> Unit, accounts: List<Account>, calendars: List<CalendarRow>,
    select: (CalendarRow, Boolean) -> Unit, columns: List<ColumnSelection>, visible: Set<Long>, toggle: (Long) -> Unit,
    add: () -> Unit, manage: () -> Unit, destinations: List<Pair<Int, () -> Unit>>) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.drawer_brand), style = MaterialTheme.typography.titleLarge)
                Text(sync?.let { stringResource(R.string.last_sync, it) } ?: stringResource(R.string.never_synced),
                    style = MaterialTheme.typography.labelSmall)
                if (!online) Text(stringResource(R.string.offline), style = MaterialTheme.typography.labelSmall)
                if (error) Text(stringResource(R.string.partial_sync), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error)
            }
            ChromeButton(R.string.refresh, refresh)
        }
        DrawerSection(R.string.view_section)
        CalendarView.entries.forEach { item ->
            Surface(shape = CircleShape, color = if (view == item) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().selectable(view == item, role = Role.Tab, onClick = { switch(item) })
                    .padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ChromeIcon(item.label, Modifier.size(16.dp))
                    Text(stringResource(item.label), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        DrawerSection(R.string.calendars)
        accounts.forEachIndexed { index, account -> key(account.key) {
            var expanded by rememberSaveable { mutableStateOf(index == 0) }
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer) {
                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                        Text(initials(account.label), style = MaterialTheme.typography.labelMedium)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(account.label, style = MaterialTheme.typography.titleSmall)
                    account.upn?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
                Text(if (expanded) "▾" else "▸")
            }
            if (expanded) {
                val groups = calendars.filter { it.accountKey == account.key }.groupBy {
                    when { it.isPerson -> R.string.people_section; it.hasExternalOwner -> R.string.shared_with_me; else -> R.string.own_calendars }
                }
                for (group in listOf(R.string.own_calendars, R.string.shared_with_me, R.string.people_section)) {
                    groups[group]?.let { rows ->
                        Text(stringResource(group), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        rows.forEach { row ->
                            Row(Modifier.fillMaxWidth().toggleable(row.selected, role = Role.Checkbox, onValueChange = { select(row, it) })
                                .heightIn(min = 32.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(row.selected, null, colors = CheckboxDefaults.colors(checkedColor = tint(row.color)))
                                Text(row.name, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        } }
        DrawerSection(R.string.columns)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            columns.forEach { col -> FilterChip(col.column.id in visible, { toggle(col.column.id) }, { Text(col.column.name) }) }
            AssistChip(add, { Text(stringResource(R.string.add_column)) })
        }
        DrawerLink(R.string.manage_columns, manage)
        HorizontalDivider()
        destinations.forEach { (label, action) -> DrawerLink(label, action) }
    }
}

@Composable private fun DrawerLink(label: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        ChromeIcon(label, Modifier.size(16.dp))
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable private fun DrawerSection(title: Int) {
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    Text(stringResource(title), Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary)
}
