package at.sw.bettercalendarm365.ui

import android.content.Context
import android.net.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.calendarOnline
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable internal fun connected(): Boolean {
    val manager = LocalContext.current.getSystemService(ConnectivityManager::class.java)!!
    val value by produceState(manager.calendarOnline(), manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { value = manager.calendarOnline() }
            override fun onLost(network: Network) { value = manager.calendarOnline() }
        }
        manager.registerDefaultNetworkCallback(callback)
        value = manager.calendarOnline()
        awaitDispose { manager.unregisterNetworkCallback(callback) }
    }
    return value
}

private data class Destination(
    val view: CalendarView,
    val day: Long? = null,
    val search: Boolean = false,
    val searchCalendar: Pair<String, String>? = null,
    @Transient val extendedHit: Entry? = null,
) : java.io.Serializable

@Composable internal fun CalendarHome(repository: CalendarRepository, accounts: List<Account>, busy: Boolean,
    refresh: () -> Unit, accountsPage: () -> Unit, diagnostics: () -> Unit, visible: Boolean = true, columnsPage: () -> Unit = {}, freeBusy: () -> Unit = {}, actionScope: kotlinx.coroutines.CoroutineScope? = null) {
    val now by produceState(ZonedDateTime.now()) {
        while (true) { value = ZonedDateTime.now(); delay(60_000 - System.currentTimeMillis() % 60_000) }
    }
    val today = now.toLocalDate()
    val locale = LocalConfiguration.current.locales[0]
    var stack by rememberSaveable { mutableStateOf(arrayListOf(Destination(CalendarView.Agenda))) }
    val current = stack.last()
    val view = current.view
    val day = current.day ?: today.toEpochDay()
    fun push(next: Destination) {
        if (current == next) return
        // Keep the root and the most recent visits when switching views repeatedly.
        stack = ArrayList(listOf(stack.first()) + stack.drop(1).takeLast(8) + next)
    }
    fun pop() { stack = ArrayList(stack.dropLast(1)) }
    fun openSearch() {
        val previous = stack.indexOfLast { it.search }
        if (previous >= 0) stack = ArrayList(stack.take(previous + 1))
        else push(current.copy(search = true, extendedHit = null))
    }
    var monthJump by rememberSaveable { mutableIntStateOf(0) }
    fun setDay(date: LocalDate) {
        if (view == CalendarView.Month) monthJump++
        stack = ArrayList(stack.dropLast(1) + current.copy(day = date.toEpochDay().takeUnless { date == today }))
    }
    val anchor = LocalDate.ofEpochDay(day)
    var limit by rememberSaveable(day) { mutableIntStateOf(30) }
    val full = DateWindow.full(today, now.zone)
    val continuousMonth = continuousMonthSetting()
    val anchorWeek = weekStart(anchor, locale)
    var monthRange by rememberSaveable(anchorWeek, continuousMonth) {
        mutableStateOf(anchorWeek.minusWeeks(1) to anchorWeek.plusWeeks(5))
    }
    var visibleMonth by rememberSaveable(anchor) { mutableStateOf(YearMonth.from(anchor)) }
    val first = when (view) {
        CalendarView.Month -> if (continuousMonth) monthRange.first.minusWeeks(6) else weekStart(anchor.withDayOfMonth(1), locale)
        CalendarView.Week -> weekStart(anchor, locale)
        else -> anchor
    }
    val until = when (view) {
        CalendarView.Agenda -> minOf(anchor.plusDays(limit.toLong()), full.until).coerceAtLeast(anchor.plusDays(1))
        CalendarView.Day -> first.plusDays(1)
        CalendarView.Week -> first.plusDays(7)
        CalendarView.Month -> if (continuousMonth) monthRange.second.plusWeeks(6) else first.plusDays(42)
    }
    val window = DateWindow(first, until, now.zone)
    val rows = key(day, view) {
        remember(window) { repository.entries(window) }.collectAsStateWithLifecycle(initialValue = null).value
    }
    val states by repository.states.collectAsStateWithLifecycle(emptyList())
    val online = connected()
    var detail by rememberSaveable { mutableStateOf<Entry?>(null) }
    val allCalendars by repository.allCalendars.collectAsStateWithLifecycle(emptyList())
    val calendars = allCalendars.filter { it.selected }
    val writable by repository.writableCalendars.collectAsStateWithLifecycle(emptyList())
    val selected = calendars.map { it.accountKey to it.id }.toSet()
    val storedColumns by remember(repository) { repository.columns.columns() }.collectAsStateWithLifecycle(emptyList())
    val defaultName = stringResource(R.string.first_column)
    val resources = LocalContext.current.resources
    // Older versions materialized the first column with its localized name when a second was added.
    val context = LocalContext.current
    val defaultNames = remember(context) {
        listOf(java.util.Locale.ENGLISH, java.util.Locale.GERMAN).map { language ->
            val config = android.content.res.Configuration(resources.configuration).apply { setLocale(language) }
            context.createConfigurationContext(config).getString(R.string.first_column)
        }.toSet()
    }
    val soleDefault = storedColumns.singleOrNull()?.column?.takeIf { it.position == 0 && it.name in defaultNames }
    val columns = if (soleDefault != null) emptyList() else storedColumns
    var activeColumn by rememberSaveable { mutableStateOf<Long?>(null) }
    val visibleKeys = columnKeys(columns, activeColumn, selected)
    if (view == CalendarView.Month && visible && !current.search && online) {
        CacheMonthRange(repository, window, calendars.filter { it.accountKey to it.id in visibleKeys }, accounts, states)
    }
    val scopedRows = rows?.filter { it.event.accountId to it.event.calendarId in visibleKeys }
    val signedOut = accounts.filter { it.msalId == null && it.state == AccountState.SIGN_IN_NEEDED }.map { it.key }.toSet()
    LaunchedEffect(signedOut) {
        if (stack.any { it.extendedHit?.event?.accountId in signedOut }) {
            stack = ArrayList(stack.map { page ->
                if (page.extendedHit?.event?.accountId in signedOut) page.copy(extendedHit = null) else page
            })
        }
    }
    val searchable = selected.filterTo(mutableSetOf()) { it.first !in signedOut }
    val extra = current.extendedHit?.takeIf { (it.event.accountId to it.event.calendarId) in searchable &&
        it.event.start(now.zone).toLocalDate() == anchor && view == CalendarView.Day }
    val dayColumns = current.searchCalendar?.takeIf { key -> columns.isNotEmpty() && key in selected && columns.none { key in it.keys } }
        ?.let { key ->
            val name = calendars.first { it.accountKey to it.id == key }.name
            columns + ColumnSelection(CalendarColumn(-1, name, columns.size), listOf(ColumnMember(-1, key.first, key.second)))
        } ?: columns
    val entries = rows.orEmpty() + listOfNotNull(extra?.takeUnless { e -> rows.orEmpty().any { it.event.sameId(e.event) } })
    val contentState = rememberSaveableStateHolder()
    BackHandler(visible && (stack.size > 1 || detail != null)) { if (detail != null) detail = null else pop() }
    if (stack.any { it.search }) {
        CalendarSearch(repository, full, now, accounts.size > 1, online, searchable,
            visible = visible && current.search, back = ::pop, show = { row, fromExtension ->
                push(Destination(CalendarView.Day, row.event.start(now.zone).toLocalDate().toEpochDay(),
                    searchCalendar = row.event.accountId to row.event.calendarId, extendedHit = row.takeIf { fromExtension }))
            })
    }
    if (!visible || current.search) return
    var creating by rememberSaveable { mutableStateOf<LocalDateTime?>(null) }
    var createTarget by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    fun closeEditor() {
        creating = null
        createTarget = null
    }
    fun createDay(date: LocalDate) { creating = date.atTime(minOf(now.hour + 1, 23), 0) }
    if (creating != null) {
        EditorRoute(repository, creating!!, null, online, ::closeEditor, ::closeEditor, preferredCalendar = createTarget)
        return
    }
    var editingColumn by rememberSaveable { mutableStateOf<Long?>(null) }
    val uiScope = rememberCoroutineScope()
    val scope = actionScope ?: uiScope
    val edited = columns.find { it.column.id == editingColumn }
    if (editingColumn == 0L || edited != null) key(editingColumn) {
        val id = edited?.column?.id
        CalendarPickerRoute(repository, accounts, allCalendars, edited, columns.flatMap { it.keys }.toSet(),
            dismiss = { editingColumn = null },
            select = { row, selected -> scope.launch { repository.select(row.accountKey, row.id, selected, id, globalPicker = id == null, soleDefault = soleDefault?.id) } },
            rename = { name -> if (id != null) scope.launch { repository.columns.rename(id, name) } },
            delete = { if (id != null) scope.launch {
                repository.columns.delete(id)
                if (activeColumn == id) activeColumn = null
                editingColumn = null
            } },
            addPerson = { account, contact -> scope.launch { repository.addPerson(account.key, contact, id) } })
    }
    if (detail != null) {
        val e = detail!!.event
        val found = entries.find { it.event.sameId(e) }
        if (found != null) DetailRoute(repository, found, now.zone, online, back = { detail = null }, onChanged = {
            stack = ArrayList(stack.map { it.copy(extendedHit = it.extendedHit?.takeUnless { hit -> hit.event.sameId(e) }) })
            detail = null
        })
        else if (rows != null) LaunchedEffect(Unit) { detail = null }
    } else {
        fun move(direction: Long) {
            setDay(when (view) {
                CalendarView.Week -> anchor.plusWeeks(direction)
                CalendarView.Month -> if (continuousMonth) visibleMonth.plusMonths(direction).atDay(1) else anchor.plusMonths(direction)
                else -> anchor.plusDays(direction)
            })
        }
        val sync = states.mapNotNull { it.lastSyncAt }.maxOrNull()?.let {
            val local = Instant.ofEpochMilli(it).atZone(now.zone)
            dateLabel(local.toLocalDate(), locale) + " " + local.format(hourFormat)
        }
        CalendarFrame(view, if (view == CalendarView.Month && continuousMonth) visibleMonth.atDay(1) else anchor, now, online, sync, states.any { it.lastError != null } || accounts.any { it.lastError != null },
            busy, refresh, { next ->
                if (next != view) push(Destination(next, if (next == CalendarView.Agenda) null else current.day))
                else if (next == CalendarView.Agenda) setDay(today)
            },
            ::move, { setDay(today) }, ::openSearch,
            accountsPage, diagnostics, columnsPage, freeBusy, swipeDays = view != CalendarView.Day || columns.isEmpty(),
            columnBar = {
                ColumnBar(columns, allCalendars, activeColumn, view == CalendarView.Day, { activeColumn = it },
                    { editingColumn = it ?: 0L }, {
                        val names = columns.map { it.column.name }.toSet()
                        val name = generateSequence(2) { it + 1 }.map { resources.getString(R.string.numbered_column, it) }
                            .first { it !in names }
                        uiScope.launch {
                            val id = repository.columns.create(name, defaultName, soleDefault?.id)
                            activeColumn = id
                            editingColumn = id
                        }
                    })
            },
            create = { creating = anchor.atTime(now.hour, if (now.minute < 30) 0 else 30).plusMinutes(30) }) {
            contentState.SaveableStateProvider(view.name) {
                when (view) {
                    CalendarView.Agenda -> if (scopedRows != null) key(day) { AgendaView(scopedRows, window, { detail = it },
                        if (until < full.until) ({ limit += 30 }) else null, ::createDay) }
                    CalendarView.Month -> MonthView(scopedRows.orEmpty(), anchor, now, ::createDay,
                        open = { detail = it }, continuous = continuousMonth, jumpTo = anchor, jumpRequest = monthJump,
                        onVisibleMonth = { visibleMonth = it }, onVisibleRange = { from, end -> monthRange = from to end }) { push(Destination(CalendarView.Day, it.toEpochDay())) }
                    else -> {
                        if (extra != null && selected.any { (account, calendar) ->
                            states.none { it.accountId == account && it.calendarId == calendar && it.covers(anchor) }
                        }) Section(stringResource(R.string.day_not_cached))
                        if (view == CalendarView.Day && columns.isNotEmpty())
                            ColumnDayGrid(dayColumns, entries, first, now, focusCalendar = current.searchCalendar, edit = { editingColumn = it.coerceAtLeast(0) },
                                create = { time, column ->
                                    val keys = column.keys
                                    createTarget = writable.firstOrNull { it.accountKey to it.id in keys }?.let { it.accountKey to it.id }
                                    creating = time
                                }) { detail = it }
                        else TimeGrid(if (view == CalendarView.Day) entries else scopedRows.orEmpty(), first,
                            if (view == CalendarView.Day) 1 else 7, now, { detail = it }, { creating = it }, ::createDay)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CalendarFrame(view: CalendarView, anchor: LocalDate, now: ZonedDateTime,
    online: Boolean, sync: String?, error: Boolean, busy: Boolean, refresh: () -> Unit,
    switch: (CalendarView) -> Unit, move: (Long) -> Unit, today: () -> Unit, search: () -> Unit,
    accounts: () -> Unit, diagnostics: () -> Unit, columns: () -> Unit = {}, freeBusy: () -> Unit = {},
    swipeDays: Boolean = true, columnBar: @Composable () -> Unit = {}, create: () -> Unit = {}, content: @Composable () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val labels = listOf(R.string.agenda, R.string.day, R.string.week, R.string.month)
    val prefs = editorPrefs()
    var settings by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(prefs.getBoolean("confirm", true)) }
    if (settings) AlertDialog({ settings = false }, title = { Text(stringResource(R.string.settings)) }, text = {
        Toggle(R.string.confirm_setting, confirm) { confirm = it; prefs.edit().putBoolean("confirm", it).apply() }
    }, confirmButton = { TextButton({ settings = false }) { Text(stringResource(R.string.ok)) } })
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.calendars), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            val searchLabel = stringResource(R.string.search)
            val ink = MaterialTheme.colorScheme.onSurface
            IconButton(search, Modifier.semantics { contentDescription = searchLabel }) {
                Canvas(Modifier.size(22.dp)) {
                    drawCircle(ink, size.width * .3f, Offset(size.width * .4f, size.height * .4f), style = Stroke(2.dp.toPx()))
                    drawLine(ink, Offset(size.width * .62f, size.height * .62f), Offset(size.width * .94f, size.height * .94f), 2.dp.toPx())
                }
            }
            Box {
                val label = stringResource(R.string.menu)
                IconButton({ menu = true }, Modifier.semantics { contentDescription = label }) { Text("⋮", style = MaterialTheme.typography.headlineSmall) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.settings)) }, { menu = false; settings = true })
                    for ((id, action) in listOf(R.string.accounts to accounts, R.string.columns to columns, R.string.free_busy to freeBusy, R.string.refresh to refresh, R.string.diagnostics to diagnostics))
                        DropdownMenuItem({ Text(stringResource(id)) }, { menu = false; action() })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            CalendarView.entries.forEachIndexed { i, v ->
                FilterChip(selected = view == v, onClick = { switch(v) }, label = { Text(stringResource(labels[i])) })
            }
        }
        columnBar()
        val monthPattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMy")
        val heading = when (view) {
            CalendarView.Month -> anchor.format(DateTimeFormatter.ofPattern(monthPattern, locale))
            CalendarView.Week -> weekStart(anchor, locale).let { dateLabel(it, locale) + " – " + dateLabel(it.plusDays(6), locale) }
            else -> dateLabel(anchor, locale)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            NavButton(R.string.previous, "‹") { move(-1) }
            Text(heading, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(today) { Text(stringResource(R.string.today)) }
            NavButton(R.string.next, "›") { move(1) }
        }
        val status = listOfNotNull(if (!online) stringResource(R.string.offline) else null,
            sync?.let { stringResource(R.string.last_sync, it) } ?: stringResource(R.string.never_synced),
            if (error) stringResource(R.string.partial_sync) else null).joinToString(" · ")
        Text(status, Modifier.padding(start = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.labelSmall,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        val navigate by rememberUpdatedState(move)
        PullToRefreshBox(busy, refresh, Modifier.fillMaxSize().pointerInput(swipeDays) {
            if (!swipeDays) return@pointerInput
            var distance = 0f
            detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                if (kotlin.math.abs(distance) > 48.dp.toPx()) navigate(if (distance < 0) 1 else -1)
            }) { change, dx -> change.consume(); distance += dx }
        }) {
            Column { content() }
            val label = stringResource(R.string.new_event)
            FloatingActionButton(create, Modifier.align(Alignment.BottomEnd).padding(16.dp).semantics { contentDescription = label }) {
                Text("+", style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

@Composable private fun NavButton(id: Int, symbol: String, action: () -> Unit) {
    val label = stringResource(id)
    IconButton(action, Modifier.semantics { contentDescription = label }) { Text(symbol, style = MaterialTheme.typography.headlineSmall) }
}
