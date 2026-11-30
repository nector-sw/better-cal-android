package at.sw.bettercalendarm365.ui

import android.os.Bundle
import at.sw.bettercalendarm365.R
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import at.sw.bettercalendarm365.data.CalendarRepository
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

    private var eventAddress by mutableStateOf<List<String>?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        eventAddress = intent.eventAddress()
    }

    private fun closeLinkedEvent() {
        eventAddress = null
        intent.removeExtra("event")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        eventAddress = intent.eventAddress()
        enableEdgeToEdge()
        val app = application as CalendarApplication
        at.sw.bettercalendarm365.data.CalendarWorker.schedule(this)
        if (savedInstanceState == null) {
            lifecycleScope.launch { reconcileReminders(this@MainActivity, rearm = true) }
            actions.run { app.repository.sync() }
        }
        setContent {
            CalendarTheme {
                val address = eventAddress
                if (address != null) {
                    LinkedEvent(app.repository, address, ::closeLinkedEvent)
                } else CalendarApp(app.repository, actions) { account -> app.auth.interactive(this, account) }
            }
        }
    }
}

private enum class Screen { HOME, ACCOUNTS, ADD, CALENDARS, DIAGNOSTICS }

@Composable
internal fun CalendarApp(repository: CalendarRepository, actions: AccountActions,
    signIn: suspend (Account) -> at.sw.bettercalendarm365.auth.Identity) {
    val accounts by repository.accounts.collectAsStateWithLifecycle(emptyList())
    AskForReminders(accounts.any { it.state == AccountState.SIGNED_IN })
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var key by rememberSaveable { mutableStateOf("") }
    val back = {
        screen = if (screen == Screen.ADD || screen == Screen.CALENDARS) Screen.ACCOUNTS else Screen.HOME
    }
    BackHandler(screen != Screen.HOME, onBack = back)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            if (screen != Screen.HOME) TextButton(onClick = back) { Text(stringResource(R.string.back)) }
            if (actions.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            CalendarHome(repository, accounts, actions.busy,
                refresh = { actions.run { repository.sync() } },
                accountsPage = { screen = Screen.ACCOUNTS }, diagnostics = { screen = Screen.DIAGNOSTICS },
                visible = screen == Screen.HOME)
            when (screen) {
                Screen.HOME -> Unit
                Screen.ACCOUNTS -> AccountList(accounts, actions.busy, { screen = Screen.ADD }) { action, account ->
                    when (action) {
                        Action.SIGN_IN -> actions.run { repository.signIn(account.key, signIn) }
                        Action.SIGN_OUT -> actions.run { repository.signOut(account.key) }
                        Action.REFRESH -> actions.run { repository.refresh(account.key) }
                        Action.REMOVE -> actions.run { repository.remove(account.key) }
                        Action.CALENDARS -> { key = account.key; screen = Screen.CALENDARS }
                    }
                }
                Screen.ADD -> AddAccount { input ->
                    actions.run { repository.add(input) }
                    screen = Screen.ACCOUNTS
                }
                Screen.CALENDARS -> Calendars(repository, actions, key, accounts.find { it.key == key }?.label.orEmpty())
                Screen.DIAGNOSTICS -> Diagnostics(accounts)
            }
        }
    }
}

@Composable
private fun Calendars(repository: CalendarRepository, actions: AccountActions, key: String, label: String) {
    val rows by remember(key) { repository.calendars(key) }.collectAsStateWithLifecycle(emptyList())
    Page(stringResource(R.string.calendars)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        if (rows.isEmpty()) Text(stringResource(R.string.no_calendars))
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().toggleable(row.selected, role = Role.Checkbox,
                onValueChange = { actions.selectCalendar(repository, key, row.id, it) }).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(row.selected, null)
                Spacer(Modifier.width(12.dp))
                Text(row.name)
            }
        }
    }
}

@Composable
private fun Diagnostics(accounts: List<Account>) {
    val locale = LocalConfiguration.current.locales[0]
    Page(stringResource(R.string.diagnostics)) {
        Text(stringResource(R.string.version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        ReminderSettings()
        accounts.forEach { account ->
            HorizontalDivider()
            Text(account.label, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.diag_tenant, account.tenant))
            Text(stringResource(R.string.diag_upn, account.upn ?: "—"))
            Text(stringResource(R.string.diag_expiry,
                account.expiresAt?.let { formatExpiry(it, locale, ZoneId.systemDefault()) } ?: "—"))
            Text(stringResource(R.string.diag_error, account.lastError ?: "—"))
        }
    }
}
