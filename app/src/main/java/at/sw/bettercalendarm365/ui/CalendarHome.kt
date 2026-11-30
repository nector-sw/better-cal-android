package at.sw.bettercalendarm365.ui

import android.net.*
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.calendarOnline
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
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

@Composable internal fun calendarRows(view: CalendarView, day: Long, continuousMonth: Boolean,
    entries: Flow<List<Entry>>): List<Entry>? =
    key(view, day.takeUnless { view == CalendarView.Month && continuousMonth }) {
        entries.collectAsStateWithLifecycle(initialValue = null).value
    }

private data class Destination(
    val view: CalendarView,
    val day: Long? = null,
    val search: Boolean = false,
    val monthNavigation: Boolean = false,
    val searchCalendar: Pair<String, String>? = null,
    @Transient val extendedHit: Entry? = null,
) : java.io.Serializable

@Composable internal fun CalendarHome(repository: CalendarRepository, accounts: List<Account>, busy: Boolean,
    refresh: () -> Unit, accountsPage: () -> Unit, diagnostics: () -> Unit, visible: Boolean = true, columnsPage: () -> Unit = {}, freeBusy: () -> Unit = {}, actionScope: kotlinx.coroutines.CoroutineScope? = null,
    settings: UiSettings = rememberUiSettings(), settingsPage: () -> Unit = {}, peoplePage: () -> Unit = {},
    remindersPage: () -> Unit = {}, selectCalendar: ((CalendarRow, Boolean) -> Unit)? = null,
    clock: Clock = Clock.systemDefaultZone()) {
    val now by produceState(ZonedDateTime.now(clock), clock) {
        while (true) { value = ZonedDateTime.now(clock); delay(60_000 - clock.millis() % 60_000) }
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
    fun setDay(date: LocalDate, monthNavigation: Boolean = false) {
        if (view == CalendarView.Month) monthJump++
        stack = ArrayList(stack.dropLast(1) + current.copy(day = date.toEpochDay().takeUnless { date == today }, monthNavigation = monthNavigation))
    }
    val anchor = LocalDate.ofEpochDay(day)
    var limit by rememberSaveable(day) { mutableIntStateOf(30) }
    val full = DateWindow.full(today, now.zone)
    val continuousMonth = settings.continuousMonth
    val anchorWeek = weekStart(anchor, locale)
    var monthRange by rememberSaveable(anchorWeek, continuousMonth) {
        mutableStateOf(anchorWeek.minusWeeks(1) to anchorWeek.plusWeeks(5))
    }
    var titleMonth by rememberSaveable { mutableStateOf(YearMonth.from(anchor)) }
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
    val rows = calendarRows(view, day, continuousMonth, remember(repository, window) { repository.entries(window) })
    val states by repository.states.collectAsStateWithLifecycle(emptyList())
    val online = connected()
    var detail by rememberSaveable { mutableStateOf<Entry?>(null) }
    val allCalendars by repository.allCalendars.collectAsStateWithLifecycle(emptyList())
    val calendars = allCalendars.filter { it.selected }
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
    val listedColumns = columns.ifEmpty {
        val id = soleDefault?.id ?: 0L
        listOf(ColumnSelection(CalendarColumn(id, defaultName, 0), selected.map { ColumnMember(id, it.first, it.second) }))
    }
    val allIds = listedColumns.map { it.column.id }.toSet()
    val visibleIds = visibleColumnIds(allIds, settings.hiddenIds)
    fun toggleColumn(id: Long) {
        val next = if (id in visibleIds) visibleIds - id else visibleIds + id
        if (next.isNotEmpty()) settings.hideColumns(allIds - next)
    }
    val weekColumns = gridColumns(listedColumns, visibleIds, selected, stringResource(R.string.unfiled))
    val visibleKeys = weekColumns.flatMap { it.keys }.toSet().intersect(selected)
    var refreshRequest by remember { mutableIntStateOf(0) }
    fun refreshViewport() { refreshRequest++; refresh() }
    var retryRequest by remember { mutableIntStateOf(0) }
    val periodFailed = if (view != CalendarView.Agenda && visible && !current.search && online) {
        val keys = visibleKeys + listOfNotNull(current.searchCalendar)
        CacheMonthRange(repository, window, calendars.filter { it.accountKey to it.id in keys }, accounts, states, refreshRequest, retryRequest)
    } else false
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
    val dayColumns = current.searchCalendar?.takeIf { key -> key in selected && key !in visibleKeys }
        ?.let { key ->
            val name = calendars.first { it.accountKey to it.id == key }.name
            weekColumns + ColumnSelection(CalendarColumn(-1, name, columns.size), listOf(ColumnMember(-1, key.first, key.second)))
        } ?: weekColumns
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
    var fromColumn by rememberSaveable { mutableStateOf(false) }
    var allDay by rememberSaveable { mutableStateOf(false) }
    var menuDay by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    menuDay?.let { date ->
        DayMenu(date, { menuDay = null }, { wholeDay ->
            menuDay = null
            allDay = wholeDay
            creating = if (wholeDay) date.atStartOfDay() else date.atTime(minOf(now.hour + 1, 23), 0)
        }, { menuDay = null; push(Destination(CalendarView.Day, date.toEpochDay())) })
    }
    fun closeEditor() {
        creating = null
        createTarget = null
        fromColumn = false
        allDay = false
    }
    fun createDay(date: LocalDate) { creating = date.atTime(minOf(now.hour + 1, 23), 0) }
    fun createInColumn(time: LocalDateTime, column: ColumnSelection) {
        fromColumn = true
        createTarget = columnCreateTarget(column, calendars)
        creating = time
    }
    if (creating != null) {
        EditorRoute(repository, creating!!, null, online, ::closeEditor, ::closeEditor, preferredCalendar = createTarget, fromColumn = fromColumn, initialAllDay = allDay)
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
            val target = when (view) {
                CalendarView.Week -> anchor.plusWeeks(direction)
                CalendarView.Month -> if (continuousMonth) titleMonth.plusMonths(direction).atDay(1) else anchor.plusMonths(direction)
                else -> anchor.plusDays(direction)
            }
            val monthNavigation = view == CalendarView.Month && continuousMonth
            if (monthNavigation) titleMonth = YearMonth.from(target)
            setDay(target, monthNavigation)
        }
        val sync = states.mapNotNull { it.lastSyncAt }.maxOrNull()?.let {
            val local = Instant.ofEpochMilli(it).atZone(now.zone)
            if (local.toLocalDate() == today) stringResource(R.string.sync_today, local.format(hourFormat))
            else dateLabel(local.toLocalDate(), locale) + " " + local.format(hourFormat)
        }
        val actionDate = when {
            view != CalendarView.Month || !continuousMonth -> anchor
            anchor in monthRange.first..<monthRange.second -> anchor
            today in monthRange.first..<monthRange.second -> today
            else -> titleMonth.atDay(1).coerceIn(monthRange.first, monthRange.second.minusDays(1))
        }
        fun switch(next: CalendarView) {
            if (next != view) push(Destination(next, if (next == CalendarView.Agenda) null else actionDate.toEpochDay().takeUnless { actionDate == today }))
            else if (next == CalendarView.Agenda) setDay(today)
        }
        fun addColumn() {
            val names = columns.map { it.column.name }.toSet()
            val name = generateSequence(2) { it + 1 }.map { resources.getString(R.string.numbered_column, it) }.first { it !in names }
            scope.launch {
                val id = repository.columns.create(name, defaultName, soleDefault?.id)
                editingColumn = id
            }
        }
        fun editColumn(id: Long) { editingColumn = if (columns.any { it.column.id == id }) id else 0L }
        CalendarFrame(view, anchor, now, busy, ::refreshViewport, { move(it) }, { setDay(today) }, ::openSearch,
            jump = ::setDay, titleMonth = titleMonth.takeIf { continuousMonth }, holdDay = { menuDay = it }, mode = settings.mode,
            retryPeriod = if (periodFailed) ({ retryRequest++ }) else null,
            drawer = { close ->
                AppDrawer(view, sync, online, states.any { it.lastError != null } || accounts.any { it.lastError != null },
                    { close(::refreshViewport) }, { close { switch(it) } }, accounts, allCalendars,
                    { row, value -> if (selectCalendar != null) selectCalendar(row, value) else scope.launch { repository.select(row.accountKey, row.id, value) } },
                    listedColumns, visibleIds, { toggleColumn(it) }, { close { addColumn() } }, { close(columnsPage) },
                    listOf(R.string.people_section to peoplePage, R.string.free_busy to freeBusy, R.string.reminders to remindersPage,
                        R.string.accounts to accountsPage, R.string.diagnostics to diagnostics, R.string.settings to settingsPage)
                        .map { (label, action) -> label to { close(action) } })
            },
            columnBar = { ColumnBar(listedColumns, allCalendars, visibleIds, { toggleColumn(it) }, { editingColumn = 0L }, columnsPage, { addColumn() }) },
            dock = { ColumnDock(listedColumns, allCalendars, visibleIds, { toggleColumn(it) }, { editColumn(it) }, columnsPage, { addColumn() }) },
            create = { creating = actionDate.atTime(now.hour, if (now.minute < 30) 0 else 30).plusMinutes(30) }) {
            contentState.SaveableStateProvider(view.name) {
                when (view) {
                    CalendarView.Agenda -> if (scopedRows != null) key(day) { AgendaView(scopedRows, window, { detail = it },
                        if (until < full.until) ({ limit += 30 }) else null, ::createDay, now = now) }
                    CalendarView.Month -> MonthView(scopedRows.orEmpty(), anchor, now, createDay = { menuDay = it },
                        open = { detail = it }, continuous = continuousMonth, jumpTo = anchor, jumpRequest = monthJump,
                        navigationMonth = YearMonth.from(anchor).takeIf { current.monthNavigation },
                        onVisibleMonth = { titleMonth = it }, onVisibleRange = { from, end -> monthRange = from to end }) { push(Destination(CalendarView.Day, it.toEpochDay())) }
                    else -> {
                        if (extra != null && selected.any { (account, calendar) ->
                            states.none { it.accountId == account && it.calendarId == calendar && it.covers(anchor) }
                        }) Section(stringResource(R.string.day_not_cached))
                        if (view == CalendarView.Day && dayColumns.isNotEmpty() && (columns.isNotEmpty() || dayColumns.any { it.column.id == -1L }))
                            ColumnDayGrid(dayColumns, entries, first, now, focusCalendar = current.searchCalendar, edit = { editColumn(it) },
                                create = ::createInColumn) { detail = it }
                        else if (view == CalendarView.Week && weekColumns.size >= 2)
                            WeekColumnGrid(weekColumns, entries, first, now = now, open = { detail = it },
                                create = ::createInColumn, createDay = { menuDay = it }, edit = { editColumn(it) })
                        else TimeGrid(entries.filter { it.event.accountId to it.event.calendarId in visibleKeys }, first,
                            if (view == CalendarView.Day) 1 else 7, now, { detail = it }, { creating = it }, { menuDay = it })
                    }
                }
            }
        }
    }
}
