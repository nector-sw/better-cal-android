package at.sw.bettercalendarm365.data

import androidx.room.withTransaction
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.core.AccountInput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import at.sw.bettercalendarm365.graph.CalendarService
import at.sw.bettercalendarm365.graph.FreeBusyUnavailable
import at.sw.bettercalendarm365.graph.GraphFailure
import com.microsoft.identity.client.exception.MsalDeclinedScopeException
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

class OfflineWrite : IOException()
class PreviousCreateTarget(val target: CalendarRow) : IOException()
class RecoveredCreate(val event: Event) : IOException()

internal enum class ViewportResult { Loaded, Skipped, Failed }

class CalendarRepository(
    private val db: CalendarDatabase,
    private val auth: AccountAuth,
    private val graph: CalendarService,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val onCalendarsChanged: suspend () -> Unit = {},
    private val hiddenColumnIds: () -> Set<Long> = { emptySet() },
    private val online: () -> Boolean = { true },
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

    val writableCalendars = dao.writableCalendars()
    val columns = db.columns()
    fun contacts(key: String) = db.events().contacts(key).map(::rankedContacts).flowOn(Dispatchers.Default)

    fun attendeeContacts(key: String) = kotlinx.coroutines.flow.combine(calendars(key), contacts(key), ::attendeeContacts)

    suspend fun addPerson(key: String, contact: Contact, columnId: Long? = null) = perform(key) { account ->
        val row = personCalendar(key, contact)
        if (row.personAddress.equals(account.upn, true) || dao.snapshot(key).any { it.id == row.id }) return@perform
        db.withTransaction {
            dao.insertCalendars(listOf(row))
            if (columnId != null && columns.exists(columnId)) columns.include(ColumnMember(columnId, key, row.id))
            else columns.assignIfUnfiled(key, row.id, hiddenColumnIds())
        }
        if (account.msalId != null && account.state != AccountState.SIGN_IN_NEEDED) syncCalendar(Session(account), row)
    }

    suspend fun removePerson(key: String, id: String) = perform(key) {
        db.withTransaction {
            val person = dao.snapshot(key).find { it.isPerson && it.id == id } ?: return@withTransaction
            columns.forgetCalendar(key, id)
            dao.deleteCalendars(listOf(person))
        }
    }

    suspend fun freeBusy(accountId: String, addresses: List<String>, day: LocalDate): List<PersonSchedule> {
        val account = requireNotNull(dao.account(accountId))
        val own = canonicalAddress(account.upn.orEmpty())
        val people = addresses.map(::canonicalAddress).distinct().filter { it != own }
        val valid = people.filter(::validAddress)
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
            val session = Session(account)
            valid.chunked(8).flatMap { batch -> session.read { graph.getSchedule(it, batch, w.start, w.end) } }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (failure !is IOException && failure !is MsalException && !requiresUi(failure)) throw failure
            emptyList()
        }
        val byAddress = remote.associateBy { canonicalAddress(it.address) }
        return listOf(self) + people.map { byAddress[it] ?: PersonSchedule(it, null) }
    }

    private suspend fun clearIdentityData(key: String) {
        val rows = dao.snapshot(key)
        dao.deleteCalendars(rows.filterNot { it.isPerson })
        for (person in rows.filter { it.isPerson }) {
            db.events().clear(key, person.id)
            db.events().reset(key, person.id)
        }
    }

    val allCalendars = dao.allCalendars()
    fun freeBusyCalendars(account: String) = db.events().freeBusyCalendars(account)
    val selectedCalendars = dao.selectedCalendars()
    val states = db.events().states()
    fun detail(account: String, calendar: String, event: String) = db.events().detail(account, calendar, event)
    fun entries(window: DateWindow) = db.events().entries(window)
    fun search(query: String, body: Boolean, window: DateWindow, now: Instant) =
        db.events().search(query, body, window, now)

    // "Accounts" keeps its existing auto-assignment. The global picker can also select unfiled calendars.
    suspend fun select(key: String, id: String, selected: Boolean, columnId: Long? = null,
        globalPicker: Boolean = false, soleDefault: Long? = null) {
        val activated = db.withTransaction {
            val row = dao.snapshot(key).find { it.id == id } ?: return@withTransaction false
            if (columnId != null) {
                if (!columns.exists(columnId)) return@withTransaction false
                val member = ColumnMember(columnId, key, id)
                if (!selected) {
                    columns.exclude(member)
                    return@withTransaction false
                }
                columns.include(member)
            } else if (globalPicker && !selected) {
                if (soleDefault != null) columns.excludeFromSoleColumn(soleDefault, key, id)
                if (columns.hasMembership(key, id)) return@withTransaction false
            }
            if (row.selected == selected) return@withTransaction false
            dao.select(key, id, selected)
            if (selected && columnId == null && (!globalPicker || soleDefault != null)) columns.assignIfUnfiled(key, id, hiddenColumnIds())
            db.events().reset(key, id)
            if (!selected) db.events().clear(key, id)
            selected
        }
        if (activated) perform(key) { account ->
            val row = dao.snapshot(key).find { it.id == id && it.selected } ?: return@perform
            if (account.msalId != null && account.state != AccountState.SIGN_IN_NEEDED) syncCalendar(Session(account), row)
        } else onCalendarsChanged()
    }

    val cacheStats = db.events().cacheStats()

    suspend fun fullSync(clearCache: Boolean = false) {
        if (online()) syncAccounts(forceFull = true, clearCache = clearCache)
    }

    suspend fun sync() = syncAccounts(forceFull = false, clearCache = false)

    private suspend fun syncAccounts(forceFull: Boolean, clearCache: Boolean) {
        val candidates = accounts.first()
        if (candidates.isEmpty()) return
        try {
            for (candidate in candidates) perform(candidate.key, notify = !forceFull) { account ->
                if (account.msalId != null && account.state != AccountState.SIGN_IN_NEEDED)
                    synchronize(account, forceFull, clearCache)
            }
        } finally {
            if (forceFull) withContext(kotlinx.coroutines.NonCancellable) { onCalendarsChanged() }
        }
    }

    private class ClaimsRequired(val claims: String?, val reason: Exception) : Exception(reason)

    private suspend fun <T> recordDeclinedScopes(account: Account, acquire: suspend () -> T): T = try {
        acquire()
    } catch (failure: MsalDeclinedScopeException) {
        dao.recordScopes(account.key, account.msalId, failure.grantedScopes.sorted().joinToString(", "))
        throw failure
    }

    // A session spans discovery and all calendarView pages for one account.
    private inner class Session(val account: Account) {
        private var access: Access? = null
        private suspend fun acquire(binding: Account, force: Boolean = false): Access {
            val token = recordDeclinedScopes(binding) { auth.silent(binding, force) }
            dao.recordScopes(account.key, account.msalId, token.scopes.sorted().joinToString(", "))
            access = token
            return token
        }

        suspend fun <T> read(fetch: suspend (String) -> T): T {
            val current = access ?: acquire(account)
            try {
                return fetch(current.token)
            } catch (failure: GraphFailure) {
                if (failure.status != 401) throw failure
                val challenged = account.copy(pendingClaims = failure.claims)
                try {
                    val fresh = acquire(challenged, true)
                    return fetch(fresh.token)
                } catch (retry: Exception) {
                    if (requiresUi(retry)) throw ClaimsRequired((retry as? GraphFailure)?.claims ?: failure.claims, retry)
                    throw retry
                }
            }
        }
        val expiresAt get() = access?.expiresAt
    }

    private data class PendingCreate(val calendar: CalendarRow, val write: EventWrite)
    private val uncertainCreates = mutableMapOf<String, PendingCreate>()

    private suspend fun <T> eventOperation(calendar: CalendarRow, block: suspend (Session, CalendarRow) -> T): T =
        operations.withLock {
            if (!online()) throw OfflineWrite()
            val account = dao.account(calendar.accountKey) ?: throw SignInNeeded()
            val target = dao.snapshot(account.key).first { it.id == calendar.id }
            try {
                block(Session(account), target)
            } catch (failure: Exception) {
                if (requiresUi(failure) || failure is MsalException) {
                    dao.update(requireNotNull(dao.account(account.key)).copy(state = if (requiresUi(failure)) AccountState.SIGN_IN_NEEDED else AccountState.ERROR,
                        lastError = errorCode(failure), pendingClaims = (failure as? ClaimsRequired)?.claims ?: account.pendingClaims))
                    onCalendarsChanged()
                    throw IOException(errorCode(failure))
                }
                throw failure
            } finally {
                // A local deselection can finish while an accepted write is being reconciled.
                if (target.selected) db.withTransaction {
                    if (!dao.isSelected(target.accountKey, target.id)) {
                        db.events().clear(target.accountKey, target.id)
                        db.events().reset(target.accountKey, target.id)
                    }
                }
            }
        }

    internal suspend fun cacheMonthRange(calendar: CalendarRow, identity: String, window: DateWindow,
        previous: DateWindow?): ViewportResult = withContext(Dispatchers.IO) {
        var result = ViewportResult.Skipped
        perform(calendar.accountKey) { account ->
            if (!online() || account.msalId != identity || account.state == AccountState.SIGN_IN_NEEDED) return@perform
            val key = calendar.accountKey
            val id = calendar.id
            val target = dao.snapshot(key).find { it.id == id && it.selected } ?: return@perform
            val events = db.events()
            val session = Session(account)
            for (range in missingMonthRanges(window, events.state(key, id), previous)) {
                val rows = try {
                    session.read { graph.calendarView(it, target, range) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (unavailable: FreeBusyUnavailable) {
                    markUnavailable(target)
                    return@perform
                } catch (failure: Exception) {
                    result = ViewportResult.Failed
                    if (requiresUi(failure)) throw failure
                    return@perform
                }
                db.withTransaction {
                    if (dao.isSelected(key, id)) {
                        events.deleteRange(key, id, range.first.toString(), range.until.toString(), range.start.toEpochMilli(), range.end.toEpochMilli())
                        events.put(rows)
                    }
                }
            }
            result = ViewportResult.Loaded
        }
        result
    }

    suspend fun loadEvent(calendar: CalendarRow, id: String): Event = eventOperation(calendar) { session, target ->
        session.read { graph.event(it, target, id) }
    }

    // A confirmed mutation and its Room reconciliation share the sync mutex. An
    // overlapping calendarView read can never replace the result with older data.
    suspend fun writeEvent(calendar: CalendarRow, id: String?, prepare: (Account, Event?) -> EventWrite,
        focus: LocalDate? = null, confirm: suspend (EventWrite) -> Boolean): Boolean = eventOperation(calendar) { session, target ->
        val current = id?.let { session.read { token -> graph.event(token, target, it) } }
        val owner = target.ownerAddress?.takeUnless { address ->
            listOfNotNull(session.account.mail, session.account.upn).any { it.equals(address, true) }
        }
        val write = prepare(session.account, current).copy(series = current?.type == "seriesMaster",
            sender = session.account.mail ?: session.account.upn, calendarName = listOfNotNull(target.name, owner).joinToString(" · "))
        require(write.id == id)
        check(when {
            write.reply != null -> current?.answerable(target, session.account) == true
            !target.canEdit -> false
            current == null -> write.method == "POST"
            current.organized() && current.editable(target) -> true
            write.method == "DELETE" -> current.removableCancellation(target)
            write.method == "PATCH" -> current.editable(target) &&
                write.body?.keys?.all { it in personalFields } == true
            else -> false
        })
        if (write.method == "PATCH" && write.body?.isEmpty() == true) {
            db.events().put(listOfNotNull(current?.takeUnless { it.type == "seriesMaster" }?.forCache()))
            onCalendarsChanged()
            return@eventOperation true
        }
        val transaction = write.body?.get("transactionId")?.jsonPrimitive?.content
        val pending = uncertainCreates[transaction]
        if (pending != null && (pending.calendar.accountKey != target.accountKey || pending.calendar.id != target.id))
            throw PreviousCreateTarget(pending.calendar)
        var result = if (pending != null) session.read { graph.findCreation(it, target, requireNotNull(transaction), requireNotNull(pending.write.creationWindow)) } else null
        if (pending != null && result != null && pending.write.body != write.body) {
            reconcileWrite(session, target, null, pending.write, result, transaction, focus)
            uncertainCreates.remove(transaction)
            throw RecoveredCreate(result)
        }
        if (result == null) {
            if (write.recipients.isNotEmpty() && !confirm(write)) return@eventOperation false
            if (!online()) throw OfflineWrite()
            if (transaction != null) uncertainCreates[transaction] = PendingCreate(target, write)
            try {
                result = session.read { graph.mutate(it, target, write) }
            } catch (failure: GraphFailure) {
                if (failure.status in 400..499 && failure.status != 408) uncertainCreates.remove(transaction)
                throw failure
            }
        }
        withContext(kotlinx.coroutines.NonCancellable) {
            reconcileWrite(session, target, current, write, result, transaction, focus)
        }
        uncertainCreates.remove(transaction)
        true
    }

    private suspend fun reconcileWrite(session: Session, target: CalendarRow, current: Event?, write: EventWrite,
        result: Event?, transaction: String?, focus: LocalDate?) {
        val events = db.events()
        val id = write.id
        val series = current?.type == "seriesMaster" || result?.type == "seriesMaster" || write.body?.containsKey("recurrence") == true
        if (write.method == "DELETE" || write.reply == Reply.Decline) events.removeEvent(target.accountKey, target.id, requireNotNull(id))
        else if (!series) {
            val saved = result ?: current?.let { if (write.reply == null) null else it.copy(responseStatus = write.reply.status) }
            if (saved != null) events.put(listOf(saved.forCache()))
        }
        // Graph has accepted the mutation. Record failures of follow-up reads
        // as sync errors so the user never resubmits an accepted invitation.
        try {
            when {
                series -> {
                    syncCalendar(session, target, nearOnly = true)
                    val near = DateWindow.near(LocalDate.now(clock), clock.zone)
                    if (focus != null && (focus < near.first || focus >= near.until)) {
                        val day = DateWindow(focus, focus.plusDays(1), clock.zone)
                        val rows = session.read { graph.calendarView(it, target, day) }
                        db.withTransaction {
                            events.deleteRange(target.accountKey, target.id, day.first.toString(), day.until.toString(),
                                day.start.toEpochMilli(), day.end.toEpochMilli())
                            events.put(rows)
                        }
                    }
                }
                result != null || write.method == "DELETE" || write.reply == Reply.Decline -> Unit
                id != null -> {
                    val fresh = session.read { graph.event(it, target, id) }
                    events.put(listOf((write.reply?.let { fresh.copy(responseStatus = it.status) } ?: fresh).forCache()))
                }
                transaction != null -> {
                    val created = session.read { graph.findCreation(it, target, transaction, requireNotNull(write.creationWindow)) }
                    events.put(listOf(checkNotNull(created).forCache()))
                }
            }
        } catch (failure: Exception) {
            val state = events.state(target.accountKey, target.id) ?: SyncState(target.accountKey, target.id)
            events.save(state.copy(lastError = errorCode(failure)))
            if (requiresUi(failure)) dao.update(requireNotNull(dao.account(session.account.key)).copy(state = AccountState.SIGN_IN_NEEDED,
                lastError = errorCode(failure), pendingClaims = (failure as? ClaimsRequired)?.claims))
        } finally {
            // A calendarView immediately after an accepted series cancellation
            // can still include old occurrences.
            if (series && (write.method == "DELETE" || write.reply == Reply.Decline))
                events.removeEvent(target.accountKey, target.id, requireNotNull(id))
            onCalendarsChanged()
        }
    }

    suspend fun signIn(key: String, acquire: suspend (Account) -> Identity) = perform(key) { old ->
        val identity = recordDeclinedScopes(old) { acquire(old) }
        val changed = old.msalId != identity.id
        if (changed) release(old)
        val account = old.copy(msalId = identity.id, upn = identity.username,
            mail = if (changed) null else old.mail, displayName = if (changed) null else old.displayName,
            grantedScopes = identity.scopes.sorted().joinToString(", "),
            discoveryReport = if (changed) null else old.discoveryReport,
            expiresAt = identity.expiresAt, pendingClaims = null, state = AccountState.SIGNED_IN, lastError = null)
        db.withTransaction {
            if (changed) clearIdentityData(key)
            dao.update(account)
        }
        synchronize(account)
    }

    suspend fun refresh(key: String) = perform(key) { synchronize(it) }

    private suspend fun synchronize(account: Account, forceFull: Boolean = false, clearCache: Boolean = false) = withContext(Dispatchers.IO) {
        val session = Session(account)
        val (me, listing) = session.read { graph.me(it) to graph.calendars(it) }
        val selected = db.withTransaction {
            val previous = dao.snapshot(account.key).associateBy { it.id }
            val ownAddresses = listOfNotNull(me.mail, me.userPrincipalName, account.upn)
            val rows = listing.calendars.map {
                val owner = it.owner?.address?.trim().orEmpty()
                val isDefault = if (listing.defaultId == null) previous[it.id]?.isDefault == true else it.id == listing.defaultId
                CalendarRow(account.key, it.id, it.name, it.hexColor?.takeIf(String::isNotBlank) ?: it.color, it.canEdit,
                    isDefault, previous[it.id]?.selected ?: isDefault, it.groupId,
                    ownerAddress = owner.takeIf(String::isNotEmpty), hasExternalOwner = owner.isNotEmpty() && ownAddresses.none { address -> owner.equals(address, true) })
            }
            val ids = rows.mapTo(mutableSetOf()) { it.id }
            val report = listing.report
            val absent = previous.values.filter { it.id !in ids }
            val (retained, removed) = absent.partition {
                it.isPerson || report.throttled || (listing.defaultId == null && it.isDefault) ||
                    !report.primary.complete || !report.groups.complete ||
                    report.perGroup[it.groupId]?.complete == false
            }
            dao.deleteCalendars(removed)
            dao.insertCalendars(rows)
            if (listing.defaultId != null) {
                dao.insertCalendars(retained.filter { !it.isPerson && it.isDefault != (it.id == listing.defaultId) }
                    .map { it.copy(isDefault = it.id == listing.defaultId) })
            }
            for (row in rows) if (row.selected && row.id !in previous) columns.assignIfUnfiled(account.key, row.id, hiddenColumnIds())
            val merged = rows + retained
            val shared = merged.count { !it.isPerson && it.hasExternalOwner }
            dao.update(requireNotNull(dao.account(account.key)).copy(expiresAt = session.expiresAt, pendingClaims = null,
                discoveryReport = Json.encodeToString(report.copy(shared = shared)),
                mail = me.mail, upn = me.userPrincipalName, displayName = me.displayName,
                state = AccountState.SIGNED_IN, lastError = null))
            merged.filter { it.selected }
        }
        for (calendar in selected) syncCalendar(session, calendar, forceFull = forceFull, clearCache = clearCache)
    }

    private suspend fun syncCalendar(session: Session, calendar: CalendarRow, nearOnly: Boolean = false,
        forceFull: Boolean = false, clearCache: Boolean = false) {
        val events = db.events()
        val key = calendar.accountKey
        val id = calendar.id
        val old = events.state(key, id) ?: SyncState(key, id)
        val now = clock.millis()
        val full = forceFull || !nearOnly && (old.lastFullSyncAt?.let { now - it !in 0 until Duration.ofDays(1).toMillis() } ?: true)
        val today = LocalDate.now(clock)
        val near = DateWindow.near(today, clock.zone)
        var w = if (full) DateWindow.full(today, clock.zone) else near
        var fullFailure: Exception? = null
        suspend fun fetch() = session.read { graph.calendarView(it, calendar, w) }
        try {
            val rows = try {
                fetch()
            } catch (failure: Exception) {
                if (forceFull || !full || failure is CancellationException || failure is FreeBusyUnavailable) throw failure
                fullFailure = failure
                w = near
                fetch()
            }
            val fullSuccess = full && fullFailure == null
            db.withTransaction {
                if (calendar.selected && !dao.isSelected(key, id)) return@withTransaction
                if (clearCache) events.clear(key, id)
                else events.deleteRange(key, id, w.first.toString(), w.until.toString(), w.start.toEpochMilli(), w.end.toEpochMilli())
                events.put(rows)
                if (fullSuccess && !clearCache) events.trim(key, id, w.first.toString(), w.until.toString(), w.start.toEpochMilli(), w.end.toEpochMilli())
                events.save(old.copy(windowStart = if (fullSuccess || old.lastFullSyncAt == null) w.first.toString() else old.windowStart,
                    windowEnd = if (fullSuccess || old.lastFullSyncAt == null) w.until.toString() else old.windowEnd,
                    lastSyncAt = now, lastFullSyncAt = if (fullSuccess) now else old.lastFullSyncAt,
                    freeBusyUnavailable = false, lastError = fullFailure?.let(::errorCode)))
            }
        } catch (unavailable: FreeBusyUnavailable) {
            markUnavailable(calendar)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            db.withTransaction {
                if (!calendar.selected || dao.isSelected(key, id)) events.save(old.copy(lastError = errorCode(failure)))
            }
            fullFailure?.takeIf(::requiresUi)?.let { throw it }
            if (requiresUi(failure)) throw failure
        }
        fullFailure?.takeIf(::requiresUi)?.let { throw it }
    }

    private suspend fun markUnavailable(calendar: CalendarRow) = db.withTransaction {
        val key = calendar.accountKey
        val id = calendar.id
        if (calendar.selected && !dao.isSelected(key, id)) return@withTransaction
        db.events().clear(key, id)
        db.events().save(SyncState(key, id, lastSyncAt = clock.millis(), freeBusyUnavailable = true))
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
                    session.read { token -> graph.calendarView(token, calendar, window, allowSchedule = false) { EventSearch.matches(it, tokens, body) } }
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
            dao.update(account.copy(msalId = null, grantedScopes = null, discoveryReport = null, pendingClaims = null, expiresAt = null, displayName = null,
                state = AccountState.SIGN_IN_NEEDED, lastError = null, mail = null))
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

    private suspend fun perform(key: String, notify: Boolean = true, action: suspend (Account) -> Unit) {
        operations.withLock {
            val account = dao.account(key) ?: return
            try {
                action(account)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: SignInCancelled) {
                return
            } catch (failure: Exception) {
                val current = dao.account(key) ?: return@withLock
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
        if (notify) onCalendarsChanged()
    }

    private fun requiresUi(failure: Exception) = failure is ClaimsRequired || failure is MsalUiRequiredException || failure is SignInNeeded ||
        (failure is GraphFailure && failure.status == 401)

    private fun errorCode(failure: Exception): String = when (failure) {
        is ClaimsRequired -> errorCode(failure.reason)
        is MsalException -> authError(failure)
        is SignInNeeded -> "account_missing"
        is GraphFailure -> "graph_http_${failure.status}"
        is IOException -> "io_error"
        else -> "operation_failed"
    }
}
