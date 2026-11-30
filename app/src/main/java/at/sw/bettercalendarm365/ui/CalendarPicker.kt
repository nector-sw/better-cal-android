package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*

@Composable private fun CalendarDot(row: CalendarRow) {
    Spacer(Modifier.size(9.dp).background(tint(row), CircleShape))
}

@Composable internal fun ColumnBar(columns: List<ColumnSelection>, calendars: List<CalendarRow>, visible: Set<Long>,
    toggle: (Long) -> Unit, pick: () -> Unit, manage: () -> Unit, add: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val selected = calendars.filter { it.selected }
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        CompactChip(pick, tonal = true) {
            Spacer(Modifier.size(8.dp).background(selected.firstOrNull()?.let { tint(it) } ?: MaterialTheme.colorScheme.primary, CircleShape))
            Text(stringResource(R.string.calendar_count, selected.size) + " ▾")
        }
        Box(Modifier.weight(1f)) {
            val names = columns.filter { it.column.id in visible }.joinToString(" + ") { it.column.name }
            val label = stringResource(R.string.visible_columns)
            CompactChip({ menu = true }, modifier = Modifier.semantics { contentDescription = label }) {
                ChromeIcon(R.string.columns, Modifier.size(14.dp))
                Text(names.ifEmpty { stringResource(R.string.columns) }, Modifier.weight(1f, fill = false),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("▾")
            }
            DropdownMenu(menu, { menu = false }) {
                columns.forEach { col ->
                    val id = col.column.id
                    Row(Modifier.fillMaxWidth().toggleable(id in visible, role = Role.Checkbox,
                        onValueChange = { toggle(id) }).padding(horizontal = 12.dp).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(id in visible, null)
                        Text(col.column.name)
                    }
                }
                HorizontalDivider()
                DropdownMenuItem({ Text(stringResource(R.string.manage_columns)) }, { menu = false; manage() })
            }
        }
        CompactChip(add) { Text(stringResource(R.string.add_column)) }
    }
}

@Composable private fun CompactChip(click: () -> Unit, tonal: Boolean = false, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, modifier = modifier, shape = MaterialTheme.shapes.small,
        color = if (tonal) colors.secondaryContainer else colors.surface,
        border = if (tonal) null else BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.heightIn(min = 30.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            ProvideTextStyle(MaterialTheme.typography.labelMedium) { content() }
        }
    }
}

internal data class PickerRow(val calendar: CalendarRow, val account: Account, val subtitle: String)

internal fun filterCalendars(rows: List<PickerRow>, query: String): List<PickerRow> {
    val words = EventSearch.normalizedWords(query)
    if (words.isEmpty()) return rows
    return rows.filter { row ->
        val text = EventSearch.normalize("${row.calendar.name} ${row.account.label} ${row.subtitle}")
        words.all(text::contains)
    }
}

@Composable internal fun CalendarPickerRoute(repository: CalendarRepository, accounts: List<Account>,
    calendars: List<CalendarRow>, column: ColumnSelection?, assigned: Set<Pair<String, String>>,
    dismiss: () -> Unit, select: (CalendarRow, Boolean) -> Unit, rename: (String) -> Unit, delete: () -> Unit,
    addPerson: (Account, Contact) -> Unit) {
    var pickingAccount by rememberSaveable { mutableStateOf(false) }
    var personAccount by rememberSaveable { mutableStateOf<String?>(null) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val rows = buildList {
        for (account in accounts) {
            val availability by remember(repository, account.key) { repository.freeBusyCalendars(account.key) }
                .collectAsStateWithLifecycle(emptyList())
            for (row in calendars.filter { it.accountKey == account.key }) {
                val owner = if (row.isPerson) row.personAddress else row.ownerAddress ?: account.upn ?: account.label
                val kind = when {
                    row.id in availability -> stringResource(R.string.availability_only)
                    row.isPerson -> stringResource(R.string.person_calendar)
                    row.hasExternalOwner -> stringResource(R.string.shared_calendar)
                    else -> null
                }
                add(PickerRow(row, account, listOfNotNull(kind, owner).joinToString(" · ")))
            }
        }
    }
    val sheetState = rememberSaveableStateHolder()
    if (!pickingAccount && !renaming && accounts.none { it.key == personAccount }) {
        sheetState.SaveableStateProvider("picker") {
            CalendarPickerSheet(column, rows, assigned, dismiss, select, accounts.isNotEmpty(), {
                if (accounts.size == 1) personAccount = accounts.single().key else pickingAccount = true
            }, { renaming = true }, delete)
        }
    }
    if (pickingAccount) AlertDialog({ pickingAccount = false }, properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(.92f), title = { Text(stringResource(R.string.choose_account)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            accounts.forEach { account -> TextButton({ pickingAccount = false; personAccount = account.key }) { Text(account.label) } }
        } }, confirmButton = {}, dismissButton = { TextButton({ pickingAccount = false }) { Text(stringResource(R.string.cancel)) } })
    accounts.find { it.key == personAccount }?.let { account ->
        AccountPersonDialog(repository, account, calendars.filter { it.accountKey == account.key }, { personAccount = null }) {
            personAccount = null
            addPerson(account, it)
        }
    }
    if (renaming && column != null) {
        var name by rememberSaveable { mutableStateOf(column.column.name) }
        AlertDialog({ renaming = false }, properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(.92f), title = { Text(stringResource(R.string.rename_column)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.column_name)) }) },
            confirmButton = { TextButton({ rename(name.trim()); renaming = false }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save_column)) } },
            dismissButton = { TextButton({ renaming = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CalendarPickerSheet(column: ColumnSelection?, rows: List<PickerRow>, assigned: Set<Pair<String, String>>,
    dismiss: () -> Unit, select: (CalendarRow, Boolean) -> Unit, canAddPerson: Boolean, addPerson: () -> Unit,
    rename: () -> Unit, delete: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet) {
        var query by rememberSaveable { mutableStateOf("") }
        val matches = remember(rows, query) { filterCalendars(rows, query) }
        val members = column?.keys
        fun checked(c: CalendarRow) = c.selected && (members == null || c.accountKey to c.id in members)
        fun enabled(c: CalendarRow) = members != null || !c.selected || c.accountKey to c.id !in assigned
        fun toggleFirst() { matches.firstOrNull()?.calendar?.takeIf(::enabled)?.let { select(it, !checked(it)) } }
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) {
            focus.requestFocus()
            keyboard?.show()
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(column?.column?.name ?: stringResource(R.string.calendars), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                val close = stringResource(R.string.close_picker)
                IconButton(dismiss, Modifier.semantics { contentDescription = close }) { Text("×", style = MaterialTheme.typography.titleLarge) }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp).focusRequester(focus)
                .onPreviewKeyEvent {
                    if (it.key != Key.Enter && it.key != Key.NumPadEnter) false
                    else { if (it.type == KeyEventType.KeyUp) toggleFirst(); true }
                }, singleLine = true, label = { Text(stringResource(R.string.calendar_query)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { toggleFirst() }))
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (matches.isEmpty()) item { Text(stringResource(R.string.calendar_no_matches), Modifier.padding(vertical = 12.dp)) }
                matches.groupBy { it.account }.forEach { (account, group) ->
                    item { Text(account.label, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary) }
                    items(group) { (row, _, subtitle) ->
                        Row(Modifier.fillMaxWidth().toggleable(checked(row), enabled = enabled(row), role = Role.Checkbox,
                            onValueChange = { select(row, it) }).heightIn(min = 52.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Checkbox(checked(row), null, enabled = enabled(row))
                            CalendarDot(row)
                            Column {
                                Text(row.name)
                                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                item {
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                    TextButton(addPerson, enabled = canAddPerson) { Text(stringResource(R.string.add_person)) }
                    if (column != null) Row {
                        TextButton(rename) { Text(stringResource(R.string.rename_column)) }
                        TextButton(delete) { Text(stringResource(R.string.delete_column), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}
