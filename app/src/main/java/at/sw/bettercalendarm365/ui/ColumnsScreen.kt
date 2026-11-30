package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*

@Composable internal fun ColumnSwitcher(columns: List<ColumnSelection>, active: Long?, choose: (Long?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(columns.none { it.column.id == active }, { choose(null) }, { Text(stringResource(R.string.all_columns)) })
        columns.forEach { (c, _) -> FilterChip(c.id == active, { choose(c.id) }, { Text(c.name) }) }
    }
}

@Composable internal fun ColumnsScreen(columns: List<ColumnSelection>, calendars: List<CalendarRow>, accounts: List<Account>,
    save: (Long?, String, Set<Pair<String, String>>, String) -> Unit, move: (Long, Int) -> Unit, delete: (Long) -> Unit) {
    val defaultName = stringResource(R.string.first_column)
    val listed = columns.ifEmpty { listOf(ColumnSelection(CalendarColumn(name = defaultName, position = 0),
        calendars.map { ColumnMember(0, it.accountKey, it.id) })) }
    var edit by rememberSaveable { mutableStateOf<Long?>(null) }
    Page(stringResource(R.string.columns)) {
        Button({ edit = -1 }) { Text(stringResource(R.string.add_column)) }
        listed.forEachIndexed { i, (column, members) ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(column.name, style = MaterialTheme.typography.titleMedium)
                    Text(calendars.filter { c -> members.any { it.accountKey == c.accountKey && it.calendarId == c.id } }
                        .joinToString(" · ") { it.name }, style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({ edit = column.id }) { Text(stringResource(R.string.edit_column)) }
                        if (i > 0) TextButton({ move(column.id, -1) }) { Text(stringResource(R.string.move_up)) }
                        if (i < listed.lastIndex) TextButton({ move(column.id, 1) }) { Text(stringResource(R.string.move_down)) }
                        if (column.id != 0L) TextButton({ delete(column.id) }) { Text(stringResource(R.string.remove)) }
                    }
                }
            }
        }
    }
    edit?.let { id ->
        val current = listed.find { it.column.id == id }
        ColumnEditor(current, calendars, accounts, { edit = null }) { name, keys ->
            save(current?.column?.id, name, keys, defaultName)
            edit = null
        }
    }
}

@Composable internal fun ColumnEditor(current: ColumnSelection?, calendars: List<CalendarRow>, accounts: List<Account>,
    dismiss: () -> Unit, save: (String, Set<Pair<String, String>>) -> Unit) {
    var name by rememberSaveable(current?.column?.id) { mutableStateOf(current?.column?.name.orEmpty()) }
    var keys by rememberSaveable(current?.column?.id) { mutableStateOf(ArrayList(current?.keys.orEmpty())) }
    AlertDialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(.92f), title = { Text(stringResource(if (current == null) R.string.add_column else R.string.edit_column)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.column_name)) })
            for (account in accounts) {
                val rows = calendars.filter { it.accountKey == account.key }
                if (rows.isNotEmpty()) Text(account.label, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
                for (row in rows) {
                    val k = row.accountKey to row.id
                    Row(Modifier.fillMaxWidth().toggleable(k in keys, role = Role.Checkbox,
                        onValueChange = { keys = ArrayList(if (it) keys + k else keys - k) }).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(k in keys, null)
                        Text(row.name, Modifier.padding(start = 8.dp))
                    }
                }
            }
        } }, confirmButton = { TextButton({ save(name, keys.toSet()) },
            enabled = name.isNotBlank()) { Text(stringResource(R.string.save_column)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } })
}
