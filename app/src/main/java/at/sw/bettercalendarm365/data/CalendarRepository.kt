package at.sw.bettercalendarm365.data

import androidx.room.withTransaction
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.core.AccountInput
import at.sw.bettercalendarm365.graph.CalendarService
import at.sw.bettercalendarm365.graph.GraphFailure
import com.microsoft.identity.client.exception.MsalException
import com.microsoft.identity.client.exception.MsalUiRequiredException
import java.time.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CalendarRepository(
    private val db: CalendarDatabase,
    private val auth: AccountAuth,
    private val graph: CalendarService,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val dao = db.dao()
    private val operations = Mutex()
    val accounts = dao.accounts()
    fun calendars(key: String) = dao.calendars(key)

    suspend fun add(input: AccountInput) {
        require(input.valid)
        dao.insert(Account(UUID.randomUUID().toString(), input.label.trim(),
            input.clientId.trim().lowercase(), input.tenant.trim().lowercase()))
    }

    val columns = db.columns()
    fun contacts(key: String) = db.events().contacts(key).map(::rankedContacts).flowOn(Dispatchers.Default)

    suspend fun addPerson(key: String, contact: Contact) = perform(key) { account ->
        val row = personCalendar(key, contact)
        if (row.personAddress.equals(account.upn, true) || dao.snapshot(key).any { it.id == row.id }) return@perform
        dao.insertCalendars(listOf(row))
        if (account.msalId != null && account.state != AccountState.SIGN_IN_NEEDED) syncCalendar(Session(account), row)
    }

    suspend fun removePerson(key: String, id: String) = perform(key) {
        dao.deleteCalendars(dao.snapshot(key).filter { it.isPerson && it.id == id })
    }

    suspend fun freeBusy(accountId: String, addresses: List<String>, day: LocalDate): List<PersonSchedule> {
        val account = requireNotNull(dao.account(accountId))
        val own = canonicalAddress(account.upn.orEmpty())
        val people = addresses.map(::canonicalAddress).distinct().filter { it != own }
        require(people.size <= 8 && people.all(::validAddress))
        val w = DateWindow(day, day.plusDays(1), clock.zone)
        val self = db.withTransaction {
            val primary = dao.snapshot(accountId).find { it.isDefault && it.selected && !it.isPerson }
            val state = primary?.let { db.events().state(accountId, it.id) }
            val blocks = if (state?.covers(day) == true && state.lastError == null) {
                db.events().ownRange(accountId, primary.id, w.first.toString(), w.until.toString(), w.start.toEpochMilli(), w.end.toEpochMilli())
                    .filter { !it.isCancelled && it.showAs != "free" && it.responseStatus != "declined" }
                    .map { BusyBlock(it.start(clock.zone).toInstant(), it.end(clock.zone).toInstant(), it.showAs) }
            } else null
            PersonSchedule(own, blocks)
        }
        if (people.isEmpty()) return listOf(self)
        val remote = try {
            Session(account).read { graph.getSchedule(it, people, w.start, w.end) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (failure !is IOException && failure !is MsalException && !requiresUi(failure)) throw failure
            people.map { PersonSchedule(it, null) }
        }
        return listOf(self) + remote
    }

    private suspend fun clearIdentityData(key: String) {
        val rows = dao.snapshot(key)
        dao.deleteCalendars(rows.filterNot { it.isPerson })
        for (person in rows.filter { it.isPerson }) {
            db.events().clear(key, person.id)
            db.events().reset(key, person.id)
        }
    }

    val selectedCalendars = dao.selectedCalendars()
    val states = db.events().states()
    fun entries(window: DateWindow) = db.events().entries(window)
    fun search(query: String, body: Boolean, window: DateWindow, now: Instant) =
        db.events().search(query, body, window, now)

    suspend fun select(key: String, id: String, selected: Boolean) = perform(key) { account ->
        val calendar = dao.snapshot(key).find { it.id == id } ?: return@perform
        if (calendar.selected == selected) return@perform
        db.withTransaction {
            dao.select(key, id, selected)
            db.events().reset(key, id)
            if (!selected) db.events().clear(key, id)
        }
        if (selected && account.msalId != null && account.state != AccountState.SIGN_IN_NEEDED)
            syncCalendar(Session(account), calendar.copy(selected = true))
    }

    suspend fun sync() {
        for (candidate in accounts.first()) perform(candidate.key) { account ->
            if (account.msalId != null && account.state != AccountState.SIGN_IN_NEEDED) synchronize(account)
        }
    }

    private class ClaimsRequired(val claims: String?, val reason: Exception) : Exception(reason)

    // A session spans discovery and all calendarView pages for one account.
    private inner class Session(val account: Account) {
        private var access: Access? = null
        suspend fun <T> read(fetch: suspend (String) -> T): T {
            val current = access ?: auth.silent(account).also { access = it }
            try {
                return fetch(current.token)
            } catch (failure: GraphFailure) {
                if (failure.status != 401) throw failure
                val challenged = account.copy(pendingClaims = failure.claims)
                try {
                    val fresh = auth.silent(challenged, true)
                    access = fresh
                    return fetch(fresh.token)
                } catch (retry: Exception) {
                    if (requiresUi(retry)) throw ClaimsRequired((retry as? GraphFailure)?.claims ?: failure.claims, retry)
                    throw retry
                }
            }
        }
        val expiresAt get() = access?.expiresAt
    }

    suspend fun signIn(key: String, acquire: suspend (Account) -> Identity) = perform(key) { old ->
        val identity = acquire(old)
        val changed = old.msalId != identity.id
        if (changed) release(old)
        val account = old.copy(msalId = identity.id, upn = identity.username,
            displayName = if (changed) null else old.displayName,
            expiresAt = identity.expiresAt, pendingClaims = null, state = AccountState.SIGNED_IN, lastError = null)
        db.withTransaction {
            if (changed) clearIdentityData(key)
            dao.update(account)
        }
        synchronize(account)
    }

    suspend fun refresh(key: String) = perform(key) { synchronize(it) }

    private suspend fun synchronize(account: Account) = withContext(Dispatchers.IO) {
        val session = Session(account)
        val (me, calendars) = session.read { graph.me(it) to graph.calendars(it) }
        val selected = db.withTransaction {
            val previous = dao.snapshot(account.key).associateBy { it.id }
            val rows = calendars.distinctBy { it.id }.map {
                CalendarRow(account.key, it.id, it.name, it.hexColor?.takeIf(String::isNotBlank) ?: it.color, it.canEdit,
                    it.isDefaultCalendar, previous[it.id]?.selected ?: it.isDefaultCalendar, it.groupId)
            }
            val ids = rows.mapTo(mutableSetOf()) { it.id }
            dao.deleteCalendars(previous.values.filter { it.id !in ids && !it.isPerson })
            dao.insertCalendars(rows)
            dao.update(account.copy(expiresAt = session.expiresAt, pendingClaims = null, upn = me.userPrincipalName, displayName = me.displayName,
                state = AccountState.SIGNED_IN, lastError = null))
            (rows + previous.values.filter { it.isPerson }).filter { it.selected }
        }
        for (calendar in selected) syncCalendar(session, calendar)
    }

    private suspend fun syncCalendar(session: Session, calendar: CalendarRow) {
        val events = db.events()
        val key = calendar.accountKey
        val id = calendar.id
        val old = events.state(key, id) ?: SyncState(key, id)
        val now = clock.millis()
        val full = old.lastFullSyncAt?.let { now - it !in 0 until Duration.ofDays(1).toMillis() } ?: true
        val today = LocalDate.now(clock)
        val near = DateWindow.near(today, clock.zone)
        var w = if (full) DateWindow.full(today, clock.zone) else near
        var fullFailure: Exception? = null
        suspend fun fetch() = session.read { graph.calendarView(it, calendar, w) }
        try {
            val rows = try {
                fetch()
            } catch (failure: Exception) {
                if (!full || failure is CancellationException) throw failure
                fullFailure = failure
                w = near
                fetch()
            }
            val fullSuccess = full && fullFailure == null
            db.withTransaction {
                events.deleteRange(key, id, w.first.toString(), w.until.toString(), w.start.toEpochMilli(), w.end.toEpochMilli())
                events.put(rows)
                if (fullSuccess) events.trim(key, id, w.first.toString(), w.until.toString(), w.start.toEpochMilli(), w.end.toEpochMilli())
                events.save(old.copy(windowStart = if (fullSuccess || old.lastFullSyncAt == null) w.first.toString() else old.windowStart,
                    windowEnd = if (fullSuccess || old.lastFullSyncAt == null) w.until.toString() else old.windowEnd,
                    lastSyncAt = now, lastFullSyncAt = if (fullSuccess) now else old.lastFullSyncAt,
                    lastError = fullFailure?.let(::errorCode)))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            events.save(old.copy(lastError = errorCode(failure)))
            fullFailure?.takeIf(::requiresUi)?.let { throw it }
            if (requiresUi(failure)) throw failure
        }
        fullFailure?.takeIf(::requiresUi)?.let { throw it }
    }

    data class Extension(val entries: List<Entry>, val complete: Boolean)

    suspend fun extend(query: String, body: Boolean, inner: DateWindow, outer: DateWindow): Extension = withContext(Dispatchers.IO) {
        val tokens = EventSearch.tokens(query)
        val result = mutableListOf<Entry>()
        var complete = true
        for (candidate in accounts.first()) perform(candidate.key) { account ->
            val calendars = dao.snapshot(account.key).filter { it.selected }
            if (calendars.isEmpty()) return@perform
            if (account.state == AccountState.SIGN_IN_NEEDED) {
                complete = false
                return@perform
            }
            val session = Session(account)
            for (calendar in calendars) for (window in listOf(outer.copy(until = inner.first), outer.copy(first = inner.until))) {
                try {
                    session.read { token -> graph.calendarView(token, calendar, window) { EventSearch.matches(it, tokens, body) } }
                        .mapTo(result) { Entry(it, calendar.name, calendar.color, account.label) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    complete = false
                    if (requiresUi(failure)) throw failure
                }
            }
        }
        Extension(result, complete)
    }

    private suspend fun release(account: Account, bestEffort: Boolean = false) {
        val id = account.msalId ?: return
        if (dao.hasOtherBinding(account.key, id)) return
        try {
            auth.signOut(account)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (!bestEffort) throw failure
        }
    }

    suspend fun signOut(key: String) = perform(key) { account ->
        release(account)
        db.withTransaction {
            clearIdentityData(key)
            dao.update(account.copy(msalId = null, pendingClaims = null, expiresAt = null, displayName = null,
                state = AccountState.SIGN_IN_NEEDED, lastError = null))
        }
    }

    suspend fun remove(key: String) = perform(key) { account ->
        release(account, bestEffort = true)
        try {
            auth.forget(key)
        } finally {
            dao.delete(account)
        }
    }

    private suspend fun perform(key: String, action: suspend (Account) -> Unit) {
        operations.withLock {
            val account = dao.account(key) ?: return
            try {
                action(account)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: SignInCancelled) {
                return
            } catch (failure: Exception) {
                val current = dao.account(key) ?: return
                val needed = requiresUi(failure)
                val code = errorCode(failure)
                dao.update(current.copy(state = if (needed) AccountState.SIGN_IN_NEEDED else AccountState.ERROR,
                    expiresAt = if (needed) null else current.expiresAt, lastError = code,
                    pendingClaims = when (failure) {
                        is ClaimsRequired -> failure.claims ?: current.pendingClaims
                        is GraphFailure -> failure.claims ?: current.pendingClaims
                        else -> current.pendingClaims
                    }))
            }
        }
    }

    private fun requiresUi(failure: Exception) = failure is ClaimsRequired || failure is MsalUiRequiredException || failure is SignInNeeded ||
        (failure is GraphFailure && failure.status == 401)

    private fun errorCode(failure: Exception): String = when (failure) {
        is ClaimsRequired -> errorCode(failure.reason)
        is MsalException -> failure.errorCode.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,64}")) } ?: "msal_error"
        is SignInNeeded -> "account_missing"
        is GraphFailure -> "graph_http_${failure.status}"
        is IOException -> "io_error"
        else -> "operation_failed"
    }
}
