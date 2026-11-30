package at.sw.bettercalendarm365.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable internal fun CalendarSearch(repository: CalendarRepository, base: DateWindow, now: ZonedDateTime,
    multiAccount: Boolean, online: Boolean, selected: Set<Pair<String, String>>, visible: Boolean, back: () -> Unit, show: (Entry, Boolean) -> Unit) {
    val prefs = LocalContext.current.getSharedPreferences("search", Context.MODE_PRIVATE)
    var body by remember { mutableStateOf(prefs.getBoolean("description", false)) }
    var query by rememberSaveable { mutableStateOf("") }
    var settled by remember { mutableStateOf("") }
    LaunchedEffect(query) { delay(300); settled = query }
    val local = key(settled, body, base) {
        val results by remember(now) { repository.search(settled, body, base, now.toInstant()) }
            .collectAsStateWithLifecycle(initialValue = null)
        results
    }
    var years by remember(query, body, base, selected) { mutableLongStateOf(1) }
    var extra by remember(query, body, base, selected) { mutableStateOf(emptyList<Entry>()) }
    var failure by remember(query, body, base, selected) { mutableStateOf(false) }
    var loading by remember(query, body, base, selected) { mutableStateOf(false) }
    var detail by rememberSaveable(query, body, base, selected) { mutableStateOf<Entry?>(null) }
    val window = DateWindow.full(now.toLocalDate(), base.zone, years)
    val shownWindow = if (failure) DateWindow.full(now.toLocalDate(), base.zone, years + 1) else window
    val rows = remember(local, extra, now) {
        if (extra.isEmpty()) local.orEmpty() else orderedResults((local.orEmpty() + extra)
            .distinctBy { Triple(it.event.accountId, it.event.calendarId, it.event.eventId) }, now)
    }
    val scope = key(query, body, base, selected) { rememberCoroutineScope() }
    val listState = rememberLazyListState()
    if (!visible) return
    BackHandler(detail != null) { detail = null }
    if (detail == null) SearchResults(query, { query = it.take(EventSearch.MAX_QUERY_LENGTH) }, body, {
        body = it
        prefs.edit().putBoolean("description", it).apply()
    }, if (settled == query) rows else emptyList(), now, shownWindow, multiAccount, online, loading || settled != query || local == null, failure,
        back, { detail = it }, { row -> show(row, local.orEmpty().none { it.event.sameId(row.event) }) }, state = listState) {
        if (!loading && online) {
            loading = true
            scope.launch {
                try {
                    val outer = DateWindow.full(now.toLocalDate(), base.zone, years + 1)
                    val extension = repository.extend(query, body, window, outer)
                    extra = (extra + extension.entries).distinctBy { Triple(it.event.accountId, it.event.calendarId, it.event.eventId) }
                    failure = !extension.complete
                    if (extension.complete) years++
                } finally { loading = false }
            }
        }
    } else {
        val e = detail!!.event
        val current = rows.find { it.event.sameId(e) }
        if (current != null) DetailRoute(repository, current, now.zone, online, back = { detail = null }, onChanged = {
            extra = extra.filterNot { it.event.sameId(e) }
            detail = null
        })
        else LaunchedEffect(Unit) { detail = null }
    }
}

@Composable internal fun SearchResults(query: String, edit: (String) -> Unit, body: Boolean, toggle: (Boolean) -> Unit,
    rows: List<Entry>, now: ZonedDateTime, window: DateWindow, multiAccount: Boolean, online: Boolean, loading: Boolean,
    failure: Boolean, back: () -> Unit, open: (Entry) -> Unit, show: (Entry) -> Unit, state: LazyListState = rememberLazyListState(), extend: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxSize()) {
        PageHeader(R.string.search, back)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            OutlinedTextField(query, edit, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.looking_for)) })
            Row(Modifier.fillMaxWidth().toggleable(body, role = Role.Switch, onValueChange = toggle).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.description_toggle), Modifier.weight(1f))
                Switch(body, onCheckedChange = null)
            }
            Text(dateLabel(window.first, locale) + " – " + dateLabel(window.until.minusDays(1), locale),
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 10.dp))
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failure) Section(stringResource(R.string.partial_sync))
        if (EventSearch.tokens(query).isEmpty()) Section(stringResource(R.string.search_min))
        else {
            val (upcoming, past) = remember(rows, now) { rows.partition { it.event.end(now.zone) > now } }
            LazyColumn(Modifier.fillMaxSize(), state = state) {
                for ((label, section) in listOf(R.string.upcoming to upcoming, R.string.past to past)) {
                    if (section.isNotEmpty()) item { Section(stringResource(label)) }
                    items(section) { EventRow(it, now.zone, open, true, multiAccount, show) }
                }
                item {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (rows.isEmpty() && !loading) {
                            Text(stringResource(R.string.no_results), style = MaterialTheme.typography.titleLarge)
                            Button(extend, enabled = online) { Text(stringResource(R.string.range_extend)) }
                        } else TextButton(extend, enabled = online && !loading) { Text(stringResource(R.string.range_extend)) }
                        if (!online) Text(stringResource(R.string.extension_offline))
                    }
                }
            }
        }
    }
}

@Composable internal fun PageHeader(id: Int, back: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(back) { Text(stringResource(R.string.back)) }
        Text(stringResource(id), style = MaterialTheme.typography.titleLarge)
    }
}
