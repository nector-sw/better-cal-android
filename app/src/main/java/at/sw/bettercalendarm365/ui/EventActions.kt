package at.sw.bettercalendarm365.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import kotlinx.coroutines.*

@Composable internal fun editorPrefs(): SharedPreferences =
    LocalContext.current.getSharedPreferences("event-editor", Context.MODE_PRIVATE)

private class WriteState(val scope: CoroutineScope, val prefs: SharedPreferences, val settings: UiSettings, val fallback: String, val offline: String) {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var outgoing by mutableStateOf<EventWrite?>(null)
    private var decision: CompletableDeferred<Boolean>? = null

    suspend fun confirm(write: EventWrite): Boolean {
        if (!settings.confirm) return true
        val result = CompletableDeferred<Boolean>()
        decision = result
        outgoing = write
        return try { result.await() } finally { outgoing = null; decision = null }
    }
    fun decide(value: Boolean) { decision?.complete(value) }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { block() }
            catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { error = if (e is OfflineWrite) offline else e.localizedMessage ?: fallback }
            finally { busy = false }
        }
    }
}

@Composable private fun writeState(): WriteState {
    val scope = rememberCoroutineScope()
    val prefs = editorPrefs()
    val fallback = stringResource(R.string.write_error)
    val offline = stringResource(R.string.offline_write)
    val settings = rememberUiSettings()
    val state = remember { WriteState(scope, prefs, settings, fallback, offline) }
    state.outgoing?.let { ConfirmOutgoing(it, state::decide) }
    return state
}

internal fun replyLabel(reply: Reply) = when (reply) {
    Reply.Accept -> R.string.accept_event
    Reply.Tentative -> R.string.tentative_event
    Reply.Decline -> R.string.decline_event
}

@Composable internal fun ConfirmOutgoing(write: EventWrite, decide: (Boolean) -> Unit) {
    val action = write.reply?.let(::replyLabel) ?: when (write.method) {
        "POST" -> R.string.invite_mail
        "DELETE" -> R.string.cancel_mail
        else -> R.string.update_mail
    }
    AlertDialog({ decide(false) }, title = { Text(stringResource(R.string.confirm_send)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            write.sender?.let { Text(listOfNotNull(it, write.calendarName).joinToString(" · "), style = MaterialTheme.typography.bodySmall) }
            if (write.series) Text(stringResource(R.string.whole_series), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(action), style = MaterialTheme.typography.labelLarge)
            Text(write.subject, style = MaterialTheme.typography.titleMedium)
            Text(write.recipients.joinToString("\n").ifBlank { stringResource(R.string.organizer_unknown) })
        } }, confirmButton = { TextButton({ decide(true) }) { Text(stringResource(R.string.send)) } },
        dismissButton = { TextButton({ decide(false) }) { Text(stringResource(R.string.cancel)) } })
}

@Composable internal fun SeriesScope(choose: (Boolean?) -> Unit) {
    AlertDialog({ choose(null) }, title = { Text(stringResource(R.string.series_scope)) }, text = {
        Column {
            TextButton({ choose(false) }) { Text(stringResource(R.string.only_occurrence)) }
            TextButton({ choose(true) }) { Text(stringResource(R.string.whole_series)) }
        }
    }, confirmButton = { TextButton({ choose(null) }) { Text(stringResource(R.string.cancel)) } })
}

@Composable internal fun EditorRoute(repository: CalendarRepository, start: LocalDateTime, original: Event?, online: Boolean,
    back: () -> Unit, saved: () -> Unit, occurrenceDay: LocalDate? = null, preferredCalendar: Pair<String, String>? = null, initialAllDay: Boolean = false,
    fromColumn: Boolean = false) {
    val accounts by repository.accounts.collectAsStateWithLifecycle(emptyList())
    val targets by repository.writableCalendars.collectAsStateWithLifecycle(emptyList())
    val state = writeState()
    val prefs = state.prefs
    var chosen by rememberSaveable { mutableStateOf<Pair<String?, String?>>(original?.let { it.accountId to it.calendarId } ?: preferredCalendar ?:
        (if (fromColumn) null to null else prefs.getString("account", null) to prefs.getString("calendar", null))) }
    var recovered by rememberSaveable { mutableStateOf<Event?>(null) }
    var remaining by rememberSaveable { mutableStateOf<EventDraft?>(null) }
    val baseline = recovered ?: original
    val context = LocalContext.current
    val calendar = targets.firstOrNull { it.accountKey == chosen.first && it.id == chosen.second }
        ?: if (baseline == null && !fromColumn) targets.firstOrNull { it.accountKey == chosen.first && it.isDefault }
            ?: accounts.firstNotNullOfOrNull { account -> targets.firstOrNull { it.accountKey == account.key && it.isDefault } }
            ?: targets.firstOrNull() else null
    val contacts = key(calendar?.accountKey) {
        calendar?.let { remember(it.accountKey) { repository.attendeeContacts(it.accountKey) }.collectAsStateWithLifecycle(emptyList()).value }.orEmpty()
    }
    val zone = ZoneId.systemDefault()
    val initial = rememberSaveable(original, start, zone, initialAllDay) {
        original?.let { EventDraft.from(it, zone) } ?: if (initialAllDay) {
            val midnight = start.toLocalDate().atStartOfDay()
            EventDraft(midnight, midnight.plusDays(1), allDay = true)
        } else EventDraft(start)
    }
    BackHandler { if (!state.busy) back() }
    EventEditor(remaining ?: initial, baseline, calendar, accounts, targets, { chosen = it.accountKey to it.id }, contacts,
        online, state.busy, state.error, back, repository::freeBusy) { draft ->
        if (calendar != null) state.run {
            val success = try {
                repository.writeEvent(calendar, baseline?.eventId, { account, latest -> draft.write(zone, account, baseline, latest) },
                    occurrenceDay ?: draft.start.toLocalDate(), state::confirm)
            } catch (previous: PreviousCreateTarget) {
                chosen = previous.target.accountKey to previous.target.id
                state.error = context.getString(R.string.check_previous_save, previous.target.name)
                return@run
            } catch (previous: RecoveredCreate) {
                recovered = previous.event
                remaining = draft.afterRecovery(previous.event, accounts.first { it.key == calendar.accountKey })
                state.error = context.getString(R.string.recovered_event)
                return@run
            }
            if (success) {
                if (original == null) prefs.edit().putString("account", calendar.accountKey).putString("calendar", calendar.id).apply()
                saved()
            }
        }
    }
}

@Composable internal fun ResponseSection(event: Event, enabled: Boolean, respond: (Reply, String, Boolean) -> Unit) {
    var message by rememberSaveable { mutableStateOf("") }
    var send by rememberSaveable { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(message, { message = it }, Modifier.fillMaxWidth(), enabled = send && enabled,
            label = { Text(stringResource(R.string.comment)) })
        Toggle(R.string.send_response, send, enabled) { send = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (reply in Reply.entries) FilterChip(event.responseStatus == reply.status, { respond(reply, message, send) },
                enabled = enabled, label = { Text(stringResource(replyLabel(reply))) })
        }
    }
}

@Composable internal fun DetailRoute(repository: CalendarRepository, row: Entry, zone: ZoneId, online: Boolean, back: () -> Unit,
    onChanged: () -> Unit = back) {
    val event = row.event
    val calendars by remember(event.accountId) { repository.calendars(event.accountId) }.collectAsStateWithLifecycle(emptyList())
    val accounts by repository.accounts.collectAsStateWithLifecycle(emptyList())
    val calendar = calendars.find { it.id == event.calendarId }
    val account = accounts.find { it.key == event.accountId }
    var original by rememberSaveable { mutableStateOf<Event?>(null) }
    var scopeAction by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val state = writeState()
    val edit = original
    if (edit != null) {
        EditorRoute(repository, edit.start(zone).toLocalDateTime(), edit, online, { original = null }, onChanged, event.start(zone).toLocalDate())
        return
    }
    fun scoped(action: (Boolean) -> Unit) {
        if (event.seriesChoice()) scopeAction = action else action(false)
    }
    scopeAction?.let { action -> SeriesScope { series -> scopeAction = null; series?.let(action) } }
    if (deleting && calendar != null) AlertDialog({ deleting = false }, title = { Text(stringResource(R.string.delete_question)) },
        text = { Text(event.subject) }, confirmButton = {
            TextButton({ deleting = false; scoped { series -> state.run {
                if (repository.writeEvent(calendar, event.targetId(series), { _, latest -> deleteWrite(requireNotNull(latest)) }, event.start(zone).toLocalDate(), state::confirm)) onChanged()
            } } }) { Text(stringResource(R.string.delete_event)) }
        }, dismissButton = { TextButton({ deleting = false }) { Text(stringResource(R.string.cancel)) } })
    BackHandler(state.busy) {}
    EventDetail(row, zone, actions = {
        if (calendar != null && account != null) {
            val enabled = online && !state.busy
            if (!online) Text(stringResource(R.string.offline_write))
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.busy) LinearProgressIndicator()
            if (event.editable(calendar)) Row {
                Button({ scoped { series -> state.run { original = repository.loadEvent(calendar, event.targetId(series)) } } },
                    enabled = enabled) { Text(stringResource(R.string.edit_event)) }
                if (event.organized()) TextButton({ deleting = true }, enabled = enabled) { Text(stringResource(R.string.delete_event)) }
            }
            if (event.removableCancellation(calendar)) TextButton({
                state.run {
                    if (repository.writeEvent(calendar, event.eventId, { _, latest ->
                        check(latest != null && latest.removableCancellation(calendar))
                        deleteWrite(latest)
                    }, event.start(zone).toLocalDate(), state::confirm)) onChanged()
                }
            }, enabled = enabled) { Text(stringResource(R.string.remove_cancelled)) }
            if (event.answerable(calendar, account)) ResponseSection(event, enabled) { reply, message, send ->
                scoped { series -> state.run {
                    if (repository.writeEvent(calendar, event.targetId(series), { _, latest ->
                        replyWrite(requireNotNull(latest), reply, message, send)
                    }, event.start(zone).toLocalDate(), state::confirm)) onChanged()
                } }
            }
        }
    }, back = { if (!state.busy) back() })
}
