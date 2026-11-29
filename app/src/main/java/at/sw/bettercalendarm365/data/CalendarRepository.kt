package at.sw.bettercalendarm365.data

import androidx.room.withTransaction
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.core.AccountInput
import at.sw.bettercalendarm365.graph.CalendarService
import at.sw.bettercalendarm365.graph.GraphFailure
import com.microsoft.identity.client.exception.MsalException
import com.microsoft.identity.client.exception.MsalUiRequiredException
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CalendarRepository(
    private val db: CalendarDatabase,
    private val auth: AccountAuth,
    private val graph: CalendarService,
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

    suspend fun select(key: String, id: String, selected: Boolean) = dao.select(key, id, selected)

    suspend fun signIn(key: String, acquire: suspend (Account) -> Identity) = perform(key) { old ->
        val identity = acquire(old)
        val changed = old.msalId != identity.id
        if (changed) release(old)
        val account = old.copy(msalId = identity.id, upn = identity.username,
            displayName = if (changed) null else old.displayName,
            expiresAt = identity.expiresAt, state = AccountState.SIGNED_IN, lastError = null)
        db.withTransaction {
            if (changed) dao.clear(key)
            dao.update(account)
        }
        synchronize(account)
    }

    suspend fun refresh(key: String) = perform(key) { synchronize(it) }

    private suspend fun synchronize(account: Account) {
        try {
            synchronize(account, forceRefresh = false)
        } catch (failure: GraphFailure) {
            if (failure.status != 401) throw failure
            synchronize(account, forceRefresh = true)
        }
    }

    private suspend fun synchronize(account: Account, forceRefresh: Boolean) {
        val access = auth.silent(account, forceRefresh)
        val current = account.copy(expiresAt = access.expiresAt)
        dao.update(current)
        val me = graph.me(access.token)
        val calendars = graph.calendars(access.token)
        db.withTransaction {
            val previous = dao.snapshot(account.key).associateBy { it.id }
            val rows = calendars.distinctBy { it.id }.map {
                CalendarRow(account.key, it.id, it.name, it.hexColor?.takeIf(String::isNotBlank) ?: it.color, it.canEdit,
                    it.isDefaultCalendar, previous[it.id]?.selected ?: it.isDefaultCalendar)
            }
            dao.clear(account.key)
            dao.insertCalendars(rows)
            dao.update(current.copy(upn = me.userPrincipalName, displayName = me.displayName,
                state = AccountState.SIGNED_IN, lastError = null))
        }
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
            dao.clear(key)
            dao.update(account.copy(msalId = null, expiresAt = null, displayName = null,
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
                val needed = failure is MsalUiRequiredException || failure is SignInNeeded ||
                    (failure is GraphFailure && failure.status == 401)
                // Persist only bounded diagnostic codes. SDK messages and HTTP bodies can contain PII.
                val code = when (failure) {
                    is MsalException -> failure.errorCode.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,64}")) } ?: "msal_error"
                    is SignInNeeded -> "account_missing"
                    is GraphFailure -> "graph_http_${failure.status}"
                    is IOException -> "io_error"
                    else -> "operation_failed"
                }
                dao.update(current.copy(state = if (needed) AccountState.SIGN_IN_NEEDED else AccountState.ERROR,
                    expiresAt = if (needed) null else current.expiresAt, lastError = code))
            }
        }
    }
}
