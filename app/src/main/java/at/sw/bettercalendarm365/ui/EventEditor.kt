package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*

@Composable internal fun Toggle(label: Int, value: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(value, null, enabled = enabled)
    }
}

@Composable private fun Choice(label: Int, value: String, options: Map<String, Int>, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Box {
            OutlinedButton({ open = true }) { Text(options[value]?.let { stringResource(it) } ?: value) }
            DropdownMenu(open, { open = false }) {
                options.forEach { (key, id) ->
                    DropdownMenuItem({ Text(stringResource(id)) }, { open = false; change(key) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun DateTimeField(label: Int, time: LocalDateTime, dateOnly: Boolean, change: (LocalDateTime) -> Unit) {
    var date by remember { mutableStateOf(false) }
    var clock by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(label), Modifier.weight(1f))
        OutlinedButton({ date = true }) { Text(dateLabel(time.toLocalDate(), LocalConfiguration.current.locales[0])) }
        if (!dateOnly) OutlinedButton({ clock = true }) { Text(time.format(hourFormat)) }
    }
    if (date) {
        val picker = rememberDatePickerState(time.toLocalDate().toEpochDay() * 86400000L)
        DatePickerDialog({ date = false }, confirmButton = {
            TextButton({ picker.selectedDateMillis?.let { change(LocalDate.ofEpochDay(Math.floorDiv(it, 86400000L)).atTime(time.toLocalTime())) }; date = false }) {
                Text(stringResource(R.string.ok))
            }
        }, dismissButton = { TextButton({ date = false }) { Text(stringResource(R.string.cancel)) } }) { DatePicker(picker) }
    }
    if (clock) {
        val picker = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
        AlertDialog({ clock = false }, text = { TimePicker(picker) }, confirmButton = {
            TextButton({ change(time.toLocalDate().atTime(picker.hour, picker.minute)); clock = false }) { Text(stringResource(R.string.ok)) }
        }, dismissButton = { TextButton({ clock = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable private fun Field(label: Int, value: String, enabled: Boolean = true, multiline: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) },
        enabled = enabled, singleLine = !multiline, minLines = if (multiline) 2 else 1)
}

@Composable private fun RepeatFields(rule: RepeatRule, start: LocalDate, change: (RepeatRule) -> Unit) {
    Choice(R.string.repeat_event, rule.pattern, mapOf("none" to R.string.none, "daily" to R.string.daily,
        "weekly" to R.string.weekly, "absoluteMonthly" to R.string.monthly, "absoluteYearly" to R.string.yearly)) { change(rule.copy(pattern = it)) }
    if (rule.pattern == "none") return
    Field(R.string.repeat_interval, rule.interval.takeIf { it > 0 }?.toString().orEmpty()) {
        if (it.length <= 2 && it.all(Char::isDigit)) change(rule.copy(interval = it.toIntOrNull() ?: 0))
    }
    Choice(R.string.end_event, rule.range, mapOf("noEnd" to R.string.no_end, "endDate" to R.string.until_date,
        "numbered" to R.string.after_count)) { change(rule.copy(range = it)) }
    if (rule.range == "numbered") Field(R.string.repeat_count, rule.count.takeIf { it > 0 }?.toString().orEmpty()) {
        if (it.length <= 3 && it.all(Char::isDigit)) change(rule.copy(count = it.toIntOrNull() ?: 0))
    }
    if (rule.range == "endDate") DateTimeField(R.string.until_date, (rule.until ?: start.plusDays(90)).atStartOfDay(), true) {
        change(rule.copy(until = it.toLocalDate()))
    }
}

@Composable internal fun EventEditor(initial: EventDraft, original: Event?, calendar: CalendarRow?, accounts: List<Account>,
    targets: List<CalendarRow>, select: (CalendarRow) -> Unit, contacts: List<Contact>, online: Boolean, busy: Boolean,
    error: String?, back: () -> Unit, freeBusy: suspend (String, List<String>, LocalDate) -> List<PersonSchedule>,
    save: (EventDraft) -> Unit) {
    var draft by rememberSaveable(initial) { mutableStateOf(initial) }
    var address by rememberSaveable { mutableStateOf("") }
    var categories by rememberSaveable { mutableStateOf(initial.categories.joinToString("; ")) }
    var choosing by remember { mutableStateOf(false) }
    val personalOnly = original?.organized() == false
    val validTime = draft.validTimes(ZoneId.systemDefault())
    val rule = draft.repeat
    val validRepeat = rule.pattern == "none" || (rule.interval > 0 && (rule.range != "numbered" || rule.count > 0) &&
        (rule.range != "endDate" || rule.until == null || rule.until >= draft.start.toLocalDate()))
    fun add(person: Attendee) {
        if (draft.people.none { it.address.equals(person.address, true) }) draft = draft.copy(people = draft.people + person.copy(type = "required", response = ""))
        address = ""
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(back, enabled = !busy) { Text(stringResource(R.string.back)) }
            Text(stringResource(if (original == null) R.string.new_event else R.string.edit_event), Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge)
            Button({ save(draft) }, enabled = online && !busy && calendar != null && (personalOnly ||
                (draft.subject.isNotBlank() && validTime && validRepeat && address.isBlank()))) { Text(stringResource(R.string.save_event)) }
        }
        if (!online) Section(stringResource(R.string.offline_write))
        error?.let { Section(it) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!personalOnly) {
                Box {
                    val account = accounts.find { it.key == calendar?.accountKey }
                    val name = calendar?.let { listOfNotNull(account?.label, it.name).joinToString(" · ") } ?: stringResource(if (targets.isEmpty()) R.string.no_writable else R.string.choose_calendar)
                    OutlinedButton({ choosing = true }, enabled = original == null && targets.isNotEmpty() && !busy) { Text(name) }
                    DropdownMenu(choosing, { choosing = false }) {
                        accounts.forEach { a ->
                            val rows = targets.filter { it.accountKey == a.key }
                            if (rows.isNotEmpty()) Text(a.label, Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium)
                            rows.forEach { c -> DropdownMenuItem({ Text(c.name) }, { select(c); choosing = false }) }
                        }
                    }
                }
                Field(R.string.subject, draft.subject) { draft = draft.copy(subject = it) }
                Toggle(R.string.all_day, draft.allDay) { on ->
                    draft = if (on) draft.copy(allDay = true, start = draft.start.toLocalDate().atStartOfDay(),
                        end = maxOf(draft.start.toLocalDate().plusDays(1), draft.end.toLocalDate()).atStartOfDay())
                    else draft.copy(allDay = false)
                }
                DateTimeField(R.string.start_event, draft.start, draft.allDay) { draft = draft.moveStart(it) }
                DateTimeField(if (draft.allDay) R.string.end_exclusive else R.string.end_event, draft.end, draft.allDay) { draft = draft.copy(end = it) }
                if (!validTime) Text(stringResource(R.string.invalid_dates), color = MaterialTheme.colorScheme.error)
                Toggle(R.string.teams, draft.teams, original == null) { draft = draft.copy(teams = it) }
                if (draft.people.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    draft.people.forEach { p ->
                        val label = stringResource(R.string.remove_person, p.address)
                        InputChip(false, { draft = draft.copy(people = draft.people - p) }, label = { Text(p.address) },
                            modifier = Modifier.semantics { contentDescription = label }, trailingIcon = { Text("×") })
                    }
                }
                val validAddress = android.util.Patterns.EMAIL_ADDRESS.matcher(address.trim()).matches()
                fun addTyped() { if (validAddress) add(Attendee("", address.trim(), "required", "")) }
                OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.add_attendees)) }, placeholder = { Text(stringResource(R.string.address)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addTyped() }))
                if (address.isNotBlank()) {
                    TextButton(::addTyped, enabled = validAddress) { Text(stringResource(R.string.add_attendee)) }
                    for (p in remember(contacts, address) { suggestions(contacts, address) }) {
                        TextButton({ add(Attendee(p.name, p.address, "required", "")) }) { Text(listOf(p.name, p.address).filter(String::isNotBlank).joinToString(" · ")) }
                    }
                }
                var checking by rememberSaveable { mutableStateOf(false) }
                OutlinedButton({ checking = true }, enabled = calendar != null && online && validTime && address.isBlank()) {
                    Text(stringResource(R.string.show_free_busy))
                }
                if (checking && calendar != null) {
                    val duration = if (draft.allDay) 30 else Duration.between(draft.start, draft.end).toMinutes()
                        .coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
                    EditorAvailability(calendar.accountKey, draft.people.map { it.address }, draft.start.toLocalDate(), duration,
                        freeBusy, { checking = false }) { start, end ->
                        draft = draft.copy(start = start, end = end, allDay = false)
                        checking = false
                    }
                }
                Field(R.string.location, draft.location) { draft = draft.copy(location = it) }
                val locked = original?.bodyLocked() == true
                Field(R.string.description, draft.body, !locked, multiline = true) { draft = draft.copy(body = it) }
                if (locked) Text(stringResource(R.string.body_locked))
            }
            Choice(R.string.show_as, draft.showAs, mapOf("free" to R.string.free_label, "tentative" to R.string.tentative,
                "busy" to R.string.busy_label, "oof" to R.string.oof_label, "workingElsewhere" to R.string.elsewhere_label)) { draft = draft.copy(showAs = it) }
            Choice(R.string.sensitivity, draft.sensitivity, mapOf("normal" to R.string.normal_label, "personal" to R.string.personal_label,
                "private" to R.string.private_label, "confidential" to R.string.confidential_label)) { draft = draft.copy(sensitivity = it) }
            ReminderField(draft.reminder) { draft = draft.copy(reminder = it) }
            Field(R.string.categories, categories) {
                categories = it
                draft = draft.copy(categories = it.split(';', ',').map(String::trim).filter(String::isNotBlank).distinctBy(String::lowercase).take(25))
            }
            if (original == null) RepeatFields(rule, draft.start.toLocalDate()) { draft = draft.copy(repeat = it) }
            else if (!personalOnly && (original.seriesChoice() || original.type == "seriesMaster")) Section(stringResource(R.string.series_event))
            if (!validRepeat) Text(stringResource(R.string.invalid_repeat), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable private fun reminderLabel(value: Int?) = when (value) {
    null -> stringResource(R.string.none)
    0 -> stringResource(R.string.at_start)
    1440 -> stringResource(R.string.one_day)
    else -> stringResource(R.string.minutes, value)
}

@Composable private fun ReminderField(value: Int?, change: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.reminder), Modifier.weight(1f))
        Box {
            OutlinedButton({ open = true }) { Text(reminderLabel(value)) }
            DropdownMenu(open, { open = false }) {
                for (minutes in (listOf(null, 0, 5, 10, 15, 30, 60, 120, 1440) + value).distinct())
                    DropdownMenuItem({ Text(reminderLabel(minutes)) }, { change(minutes); open = false })
            }
        }
    }
}
