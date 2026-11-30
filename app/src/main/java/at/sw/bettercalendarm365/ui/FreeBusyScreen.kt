package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException

/** The account scopes both the Room calendar and the delegated Graph schedule request. */
@Composable fun FreeBusyScreen(repository: CalendarRepository, accountId: String, initialAddresses: List<String> = emptyList(),
    initialDay: LocalDate = LocalDate.now()) {
    key(accountId, initialAddresses, initialDay) {
        val calendars by remember(accountId) { repository.calendars(accountId) }.collectAsStateWithLifecycle(emptyList())
        val accounts by repository.accounts.collectAsStateWithLifecycle(emptyList())
        val account = accounts.find { it.key == accountId }
        var addresses by rememberSaveable { mutableStateOf(ArrayList(initialAddresses.map(::canonicalAddress).distinct())) }
        var dayNumber by rememberSaveable { mutableLongStateOf(initialDay.toEpochDay()) }
        var retry by remember { mutableIntStateOf(0) }
        var adding by rememberSaveable { mutableStateOf(false) }
        val day = LocalDate.ofEpochDay(dayNumber)
        val now by produceState(ZonedDateTime.now()) {
            while (true) {
                value = ZonedDateTime.now()
                kotlinx.coroutines.delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
        var schedules by remember(accountId, addresses, day, retry) { mutableStateOf<List<PersonSchedule>?>(null) }
        var failed by remember(accountId, addresses, day, retry) { mutableStateOf(false) }
        LaunchedEffect(accountId, addresses, day, retry) {
            try { schedules = repository.freeBusy(accountId, addresses, day) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
        }
        FreeBusyContent(day, now, addresses, schedules, failed, { dayNumber = it.toEpochDay() },
            { adding = true }, { addresses = ArrayList(addresses - it) }, { retry++ })
        if (adding) {
            val contacts by remember(accountId) { repository.contacts(accountId) }.collectAsStateWithLifecycle(emptyList())
            AddPersonDialog((calendars.filter { it.isPerson }.map { Contact(it.personAddress, it.name) } + contacts)
                .distinctBy { it.address }, addresses.toSet() + canonicalAddress(account?.upn.orEmpty()), { adding = false }) {
                addresses = ArrayList(addresses + it.address)
                adding = false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun FreeBusyContent(day: LocalDate, now: ZonedDateTime, addresses: List<String>, schedules: List<PersonSchedule>?,
    failed: Boolean, pickDay: (LocalDate) -> Unit, add: () -> Unit, remove: (String) -> Unit, retry: () -> Unit) {
    var duration by rememberSaveable { mutableIntStateOf(30) }
    var datePicker by rememberSaveable { mutableStateOf(false) }
    Page(stringResource(R.string.free_busy)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ pickDay(day.minusDays(1)) }) { Text("‹") }
            OutlinedButton({ datePicker = true }) { Text(dateLabel(day, LocalConfiguration.current.locales[0])) }
            TextButton({ pickDay(day.plusDays(1)) }) { Text("›") }
        }
        if (schedules == null) addresses.forEach { ParticipantLabel(it, remove) }
        OutlinedButton(add, enabled = addresses.size < 8) { Text(stringResource(R.string.add_person)) }
        Text(stringResource(R.string.fb_duration), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60, 90).forEach { minutes ->
                FilterChip(duration == minutes, { duration = minutes }, { Text(stringResource(R.string.fb_minutes, minutes)) })
            }
        }
        when {
            failed -> {
                Text(stringResource(R.string.fb_unknown))
                TextButton(retry) { Text(stringResource(R.string.fb_retry)) }
            }
            schedules == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> {
                FreeBusyPanel(day, now, schedules, duration, remove)
                if (schedules.any { it.blocks == null }) TextButton(retry) { Text(stringResource(R.string.fb_retry)) }
            }
        }
    }
    if (datePicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog({ datePicker = false }, confirmButton = {
            TextButton({ state.selectedDateMillis?.let { pickDay(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; datePicker = false }) {
                Text(stringResource(R.string.fb_day))
            }
        }, dismissButton = { TextButton({ datePicker = false }) { Text(stringResource(R.string.cancel)) } }) { DatePicker(state) }
    }
}

@Composable internal fun EditorAvailability(account: String, addresses: List<String>, day: LocalDate, minutes: Int,
    load: suspend (String, List<String>, LocalDate) -> List<PersonSchedule>, dismiss: () -> Unit,
    pick: (LocalDateTime, LocalDateTime) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    key(account, addresses, day, retry) {
        var schedules by remember { mutableStateOf<List<PersonSchedule>?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try { schedules = load(account, addresses, day) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
        }
        AlertDialog(dismiss, title = { Text(stringResource(R.string.free_busy)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(dateLabel(day, LocalConfiguration.current.locales[0]))
                val result = schedules
                when {
                    failed -> Text(stringResource(R.string.fb_unknown))
                    result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> FreeBusyPanel(day, ZonedDateTime.now(), result, minutes, pick = pick)
                }
                if (failed || result?.any { it.blocks == null } == true)
                    TextButton({ retry++ }) { Text(stringResource(R.string.fb_retry)) }
            }
        }, confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } })
    }
}

/** Availability for the supplied day and participants. The host owns date and duration controls. */
@Composable fun FreeBusyPanel(day: LocalDate, now: ZonedDateTime, schedules: List<PersonSchedule>, duration: Int,
    remove: ((String) -> Unit)? = null, pick: ((LocalDateTime, LocalDateTime) -> Unit)? = null) {
    val zone = now.zone
    val from = maxOf(day.atTime(7, 0).atZone(zone).toInstant(), now.toInstant().let {
        val minute = it.truncatedTo(ChronoUnit.MINUTES)
        if (minute == it) minute else minute.plusSeconds(60)
    })
    val slot = commonFreeSlot(schedules, from, day.atTime(20, 0).atZone(zone).toInstant(), duration)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AvailabilityTimeline(day, zone, schedules, slot, duration, remove)
        Text(stringResource(R.string.fb_slot), style = MaterialTheme.typography.titleMedium)
        Text(when {
            slot != null -> slot.atZone(zone).format(hourFormat) + " – " + slot.plusSeconds(duration * 60L).atZone(zone).format(hourFormat)
            schedules.any { it.blocks == null } -> stringResource(R.string.fb_unknown)
            else -> stringResource(R.string.fb_none)
        }, color = MaterialTheme.colorScheme.primary)
        if (slot != null && pick != null) Button({
            pick(slot.atZone(zone).toLocalDateTime(), slot.plusSeconds(duration * 60L).atZone(zone).toLocalDateTime())
        }) { Text(stringResource(R.string.use_free_slot)) }
    }
}

@Composable private fun ParticipantLabel(address: String, remove: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(address, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        val label = stringResource(R.string.fb_remove, address)
        IconButton({ remove(address) }, Modifier.semantics { contentDescription = label }) { Text("×") }
    }
}

@Composable private fun AvailabilityTimeline(day: LocalDate, zone: ZoneId, schedules: List<PersonSchedule>, slot: Instant?, minutes: Int,
    remove: ((String) -> Unit)?) {
    val start = day.atStartOfDay(zone).toInstant()
    val end = day.plusDays(1).atStartOfDay(zone).toInstant()
    val hours = Duration.between(start, end).toMinutes() / 60f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val hour = maxWidth / 13
        fun x(time: Instant) = hour * (Duration.between(start, time.coerceIn(start, end)).toMillis() / 3600000f)
        val scroll = rememberScrollState(with(LocalDensity.current) { x(day.atTime(7, 0).atZone(zone).toInstant()).roundToPx() })
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.horizontalScroll(scroll).width(hour * hours).height(22.dp)) {
                for (h in 0 until kotlin.math.ceil(hours).toInt()) {
                    val time = start.plusSeconds(h * 3600L)
                    Text(time.atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("HH")),
                        Modifier.offset(x = x(time)), style = MaterialTheme.typography.labelSmall)
                }
            }
            schedules.forEachIndexed { index, person ->
                if (index == 0) Text(stringResource(R.string.fb_self), style = MaterialTheme.typography.labelLarge)
                else if (remove != null) ParticipantLabel(person.address, remove)
                else Text(person.address, style = MaterialTheme.typography.labelLarge)
                if (person.blocks == null) Text(stringResource(R.string.fb_unknown), style = MaterialTheme.typography.bodySmall)
                else Box(Modifier.horizontalScroll(scroll).width(hour * hours).height(28.dp)
                    .clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    for (h in 1 until kotlin.math.ceil(hours).toInt()) {
                        Spacer(Modifier.offset(x = hour * h).width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                    }
                    person.blocks.filter { it.end > start && it.start < end }.forEach { block ->
                        val label = stringResource(availabilityLabel(block.status)) + " · " +
                            block.start.atZone(zone).format(hourFormat) + " – " + block.end.atZone(zone).format(hourFormat)
                        Spacer(Modifier.offset(x = x(block.start)).width((x(block.end) - x(block.start)).coerceAtLeast(1.dp))
                            .fillMaxHeight().background(MaterialTheme.colorScheme.secondary).semantics { contentDescription = label })
                    }
                    if (slot != null) Spacer(Modifier.offset(x = x(slot)).width(x(slot.plusSeconds(minutes * 60L)) - x(slot))
                        .fillMaxHeight().border(2.dp, MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

@Composable internal fun ScrollableAccounts(accounts: List<Account>, active: String, select: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        accounts.forEach { FilterChip(it.key == active, { select(it.key) }, { Text(it.label) }) }
    }
}
