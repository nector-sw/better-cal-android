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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*

@Composable
internal fun AddPersonDialog(contacts: List<Contact>, excluded: Set<String>, dismiss: () -> Unit, add: (Contact) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val address = canonicalAddress(input)
    val duplicate = address in excluded
    val valid = validAddress(address) && !duplicate
    val suggestions = remember(input, contacts, excluded) {
        val words = EventSearch.normalize(input.trim()).split(Regex("\\s+"))
        contacts.filter { contact ->
            contact.address !in excluded && words.all { it in EventSearch.normalize(contact.name + " " + contact.address) }
        }.take(5)
    }
    AlertDialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(.92f), title = { Text(stringResource(R.string.add_person)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(input, { input = it }, singleLine = true, label = { Text(stringResource(R.string.address)) },
                isError = input.isNotBlank() && !valid,
                supportingText = { if (input.isNotBlank() && !valid) Text(stringResource(
                    if (duplicate) R.string.known_address else R.string.invalid_address)) })
            suggestions.forEach { person ->
                TextButton({ input = person.address }) {
                    Text(listOf(person.name, person.address).filter(String::isNotBlank).joinToString(" · "))
                }
            }
        }
    }, confirmButton = {
        TextButton({ add(contacts.find { it.address == address } ?: Contact(address)) }, enabled = valid) {
            Text(stringResource(R.string.add_person))
        }
    }, dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun PeopleCalendars(label: String, rows: List<CalendarRow>, add: () -> Unit, select: (CalendarRow, Boolean) -> Unit,
    freeBusy: (CalendarRow) -> Unit, remove: (CalendarRow) -> Unit, unavailable: Set<String> = emptySet()) {
    Page(stringResource(R.string.calendars)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Button(add) { Text(stringResource(R.string.add_person)) }
        if (rows.isEmpty()) Text(stringResource(R.string.no_calendars))
        rows.forEach { row -> key(row.id) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).toggleable(row.selected, role = Role.Checkbox,
                    onValueChange = { select(row, it) }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(row.selected, null)
                    Spacer(Modifier.width(12.dp))
                    Spacer(Modifier.width(4.dp).height(28.dp).background(tint(row.color)))
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(row.name)
                        if (row.id in unavailable) Text(stringResource(R.string.free_busy_unavailable), style = MaterialTheme.typography.bodySmall)
                        if (row.isPerson && row.name != row.personAddress) Text(row.personAddress, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (row.isPerson) Box {
                    var expanded by remember { mutableStateOf(false) }
                    val options = stringResource(R.string.person_menu, row.name)
                    IconButton({ expanded = true }, Modifier.semantics { contentDescription = options }) { Text("⋮") }
                    DropdownMenu(expanded, { expanded = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.free_busy)) }, { expanded = false; freeBusy(row) })
                        DropdownMenuItem({ Text(stringResource(R.string.remove)) }, { expanded = false; remove(row) })
                    }
                }
            }
        } }
    }
}
