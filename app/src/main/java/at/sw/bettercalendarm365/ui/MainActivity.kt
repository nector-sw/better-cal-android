package at.sw.bettercalendarm365.ui

import android.os.Bundle
import at.sw.bettercalendarm365.R
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.*
import at.sw.bettercalendarm365.core.formatExpiry
import at.sw.bettercalendarm365.data.Account
import at.sw.bettercalendarm365.data.AccountState
import at.sw.bettercalendarm365.reminders.reconcileReminders
import at.sw.bettercalendarm365.data.CalendarRow
import at.sw.bettercalendarm365.data.Contact
import at.sw.bettercalendarm365.data.CalendarRepository
import at.sw.bettercalendarm365.data.personAddress
import at.sw.bettercalendarm365.data.canonicalAddress
import at.sw.bettercalendarm365.graph.DiscoveryReport
import at.sw.bettercalendarm365.graph.ListingCount
import kotlinx.serialization.json.Json
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AccountActions : ViewModel() {
    var busy by mutableStateOf(false)
        private set

    fun selectCalendar(repository: CalendarRepository, key: String, id: String, selected: Boolean) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { repository.select(key, id, selected) }
    }

    private val queue = Mutex()

    fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            queue.withLock {
                busy = true
                try { block() } finally { busy = false }
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    private val actions by viewModels<AccountActions>()

    private val linkedEvents = mutableStateListOf<List<String>>()

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.eventAddress()?.let { if (linkedEvents.lastOrNull() != it) linkedEvents.add(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("linkedEvents", ArrayList(linkedEvents.flatten()))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val restored = savedInstanceState?.getStringArrayList("linkedEvents")
        if (restored != null) linkedEvents.addAll(restored.chunked(3))
        else intent.eventAddress()?.let(linkedEvents::add)
        enableEdgeToEdge()
        val app = application as CalendarApplication
        at.sw.bettercalendarm365.data.CalendarWorker.schedule(this)
        if (savedInstanceState == null) {
            lifecycleScope.launch { reconcileReminders(this@MainActivity) }
            actions.run { app.repository.sync() }
        }
        setContent {
            CalendarTheme {
                CalendarApp(app.repository, actions) { account -> app.auth.interactive(this, account) }
                if (linkedEvents.isNotEmpty()) CalendarColors(app.repository) {
                    linkedEvents.forEachIndexed { index, address ->
                        key(index, address) {
                            LinkedEvent(app.repository, address) {
                                if (linkedEvents.getOrNull(index) == address) linkedEvents.removeAt(index)
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class Screen { HOME, ACCOUNTS, ADD, CALENDARS, DIAGNOSTICS, COLUMNS, FREE_BUSY, PEOPLE, SETTINGS, REMINDERS }

internal val LocalPageInAppBar = compositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SubScreenBar(title: Int, back: () -> Unit) {
    TopAppBar(title = { Text(stringResource(title)) }, navigationIcon = { ChromeButton(R.string.back, back) },
        windowInsets = WindowInsets(0))
}

@Composable
internal fun CalendarApp(repository: CalendarRepository, actions: AccountActions,
    signIn: suspend (Account) -> at.sw.bettercalendarm365.auth.Identity) {
    CalendarColors(repository) { CalendarAppContent(repository, actions, signIn) }
}

@Composable private fun CalendarAppContent(repository: CalendarRepository, actions: AccountActions,
    signIn: suspend (Account) -> at.sw.bettercalendarm365.auth.Identity) {
    val accounts by repository.accounts.collectAsStateWithLifecycle(emptyList())
    AskForReminders(accounts.any { it.state == AccountState.SIGNED_IN })
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var key by rememberSaveable { mutableStateOf("") }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    var fromPerson by rememberSaveable { mutableStateOf(false) }
    val settings = rememberUiSettings()
    var peopleOrigin by rememberSaveable { mutableStateOf(false) }
    val back = {
        screen = if (screen == Screen.ADD || screen == Screen.CALENDARS) Screen.ACCOUNTS
            else if (screen == Screen.FREE_BUSY && fromPerson) (if (peopleOrigin) Screen.PEOPLE else Screen.CALENDARS) else Screen.HOME
    }
    BackHandler(screen != Screen.HOME, onBack = back)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            val title = when (screen) {
                Screen.HOME -> null
                Screen.SETTINGS -> R.string.settings
                Screen.REMINDERS -> R.string.reminders
                Screen.PEOPLE -> R.string.people_section
                Screen.ACCOUNTS -> R.string.accounts
                Screen.ADD -> R.string.add_account
                Screen.CALENDARS -> R.string.calendars
                Screen.DIAGNOSTICS -> R.string.diagnostics
                Screen.COLUMNS -> R.string.columns
                Screen.FREE_BUSY -> R.string.free_busy
            }
            if (title != null) SubScreenBar(title, back)
            if (actions.busy && screen != Screen.HOME) LinearProgressIndicator(Modifier.fillMaxWidth())
            CalendarHome(repository, accounts, actions.busy,
                refresh = { actions.run { repository.sync() } },
                accountsPage = { screen = Screen.ACCOUNTS }, diagnostics = { screen = Screen.DIAGNOSTICS },
                settings = settings, settingsPage = { screen = Screen.SETTINGS }, remindersPage = { screen = Screen.REMINDERS },
                selectCalendar = { row, value -> actions.selectCalendar(repository, row.accountKey, row.id, value) },
                peoplePage = {
                    key = accounts.firstOrNull { it.msalId != null }?.key.orEmpty()
                    peopleOrigin = true
                    screen = Screen.PEOPLE
                }, visible = screen == Screen.HOME, actionScope = actions.viewModelScope, columnsPage = { screen = Screen.COLUMNS }, freeBusy = {
                    key = accounts.firstOrNull { it.msalId != null }?.key.orEmpty()
                    person = null; fromPerson = false; screen = Screen.FREE_BUSY
                })
            CompositionLocalProvider(LocalPageInAppBar provides true) {
                when (screen) {
                    Screen.HOME -> Unit
                    Screen.SETTINGS -> SettingsScreen(settings) { SyncSettingsSection(repository) }
                    Screen.REMINDERS -> Page(stringResource(R.string.reminders)) { ReminderSettings() }
                    Screen.PEOPLE -> {
                        val signed = accounts.filter { it.msalId != null }
                        if (signed.size > 1) ScrollableAccounts(signed, key) { key = it }
                        signed.find { it.key == key }?.let { account ->
                            Calendars(repository, actions, account, peopleOnly = true) { address ->
                                person = address; fromPerson = true; screen = Screen.FREE_BUSY
                            }
                        } ?: Text(stringResource(R.string.sign_in_needed), Modifier.padding(16.dp))
                    }
                    Screen.ACCOUNTS -> AccountList(accounts, actions.busy, { screen = Screen.ADD }) { action, account ->
                        when (action) {
                            Action.SIGN_IN -> actions.run { repository.signIn(account.key, signIn) }
                            Action.SIGN_OUT -> actions.run { repository.signOut(account.key) }
                            Action.REFRESH -> actions.run { repository.refresh(account.key) }
                            Action.REMOVE -> actions.run { repository.remove(account.key) }
                            Action.CALENDARS -> { key = account.key; peopleOrigin = false; screen = Screen.CALENDARS }
                        }
                    }
                    Screen.ADD -> AddAccount { input ->
                        actions.run { repository.add(input) }
                        screen = Screen.ACCOUNTS
                    }
                    Screen.CALENDARS -> accounts.find { it.key == key }?.let { account ->
                        Calendars(repository, actions, account) { address ->
                            person = address; fromPerson = true; screen = Screen.FREE_BUSY
                        }
                    }
                    Screen.COLUMNS -> {
                        val columns by remember(repository) { repository.columns.columns() }.collectAsStateWithLifecycle(emptyList())
                        val calendars by repository.selectedCalendars.collectAsStateWithLifecycle(emptyList())
                        ColumnsScreen(columns, calendars, accounts, { id, name, keys, default ->
                            actions.run { repository.columns.save(id, name, keys, default) }
                        }, { id, delta -> actions.run { repository.columns.move(id, delta) } },
                            { id -> actions.run { repository.columns.delete(id) } })
                    }
                    Screen.FREE_BUSY -> {
                        val signed = accounts.filter { it.msalId != null }
                        if (signed.size > 1 && !fromPerson) ScrollableAccounts(signed, key) { key = it }
                        if (signed.any { it.key == key }) FreeBusyScreen(repository, key, initialAddresses = listOfNotNull(person))
                        else Text(stringResource(R.string.sign_in_needed), Modifier.padding(16.dp))
                    }
                    Screen.DIAGNOSTICS -> Diagnostics(accounts)
                }
            }
        }
    }
}

@Composable
private fun Calendars(repository: CalendarRepository, actions: AccountActions, account: Account, peopleOnly: Boolean = false, freeBusy: (String) -> Unit) {
    val key = account.key
    val rows by remember(key) { repository.calendars(key) }.collectAsStateWithLifecycle(emptyList())
    val states by repository.states.collectAsStateWithLifecycle(emptyList())
    val unavailable = states.filter { it.accountId == key && it.freeBusyUnavailable }.map { it.calendarId }.toSet()
    var adding by rememberSaveable(key) { mutableStateOf(false) }
    PeopleCalendars(account.label, if (peopleOnly) rows.filter { it.isPerson } else rows, { adding = true }, { row, selected ->
        actions.selectCalendar(repository, key, row.id, selected)
    }, { freeBusy(it.personAddress) }, { actions.run { repository.removePerson(key, it.id) } }, unavailable)
    if (adding) {
        AccountPersonDialog(repository, account, rows, { adding = false }) { contact ->
            adding = false
            actions.run { repository.addPerson(key, contact) }
        }
    }
}

@Composable internal fun AccountPersonDialog(repository: CalendarRepository, account: Account, rows: List<CalendarRow>,
    dismiss: () -> Unit, add: (Contact) -> Unit) {
    val contacts by remember(repository, account.key) { repository.contacts(account.key) }.collectAsStateWithLifecycle(emptyList())
    AddPersonDialog(contacts, rows.filter { it.isPerson }.map { it.personAddress }.toSet() + canonicalAddress(account.upn.orEmpty()), dismiss, add)
}

@Composable
internal fun Diagnostics(accounts: List<Account>) {
    val locale = LocalConfiguration.current.locales[0]
    Page(stringResource(R.string.diagnostics)) {
        Text(stringResource(R.string.version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        accounts.forEach { account ->
            HorizontalDivider()
            Text(account.label, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.diag_tenant, account.tenant))
            Text(stringResource(R.string.diag_upn, account.upn ?: "—"))
            Text(stringResource(R.string.diag_expiry,
                account.expiresAt?.let { formatExpiry(it, locale, ZoneId.systemDefault()) } ?: "—"))
            Text(stringResource(R.string.diag_error, account.lastError ?: "—"))
            Text(stringResource(R.string.diag_scopes, account.grantedScopes?.takeIf { it.isNotBlank() } ?: "—"))
            if (account.grantedScopes != null && !hasSharedScope(account.grantedScopes)) {
                Text(stringResource(R.string.diag_shared_scope_hint), color = MaterialTheme.colorScheme.error)
            }
            val report = remember(account.discoveryReport) {
                account.discoveryReport?.let { Json.decodeFromString<DiscoveryReport>(it) }
            }
            if (report != null) {
                ListingSummary("/me/calendars", report.primary)
                report.defaultError?.let { Text("/me/calendar · $it") }
                ListingSummary(stringResource(R.string.diag_groups), report.groups)
                report.perGroup.values.forEachIndexed { index, count ->
                    ListingSummary(stringResource(R.string.diag_group, index + 1), count)
                }
                Text(stringResource(R.string.diag_shared, report.shared))
                Text(stringResource(R.string.diag_skipped, report.skipped))
            }
        }
    }
}

private fun hasSharedScope(scopes: String): Boolean = scopes.split(", ").any {
    val name = it.removePrefix("https://graph.microsoft.com/")
    name.equals("Calendars.ReadWrite.Shared", true) || name.equals("Calendars.Read.Shared", true)
}

@Composable
private fun ListingSummary(label: String, listing: ListingCount) {
    val details = if (listing.complete) emptyList() else listOfNotNull(
        stringResource(R.string.diag_incomplete), listing.error)
    Text((listOf(label, listing.count.toString()) + details).joinToString(" · "))
}
