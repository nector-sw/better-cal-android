package at.sw.bettercalendarm365.ui

import androidx.compose.runtime.*
import at.sw.bettercalendarm365.data.*
import kotlinx.coroutines.delay

@Composable internal fun CacheMonthRange(repository: CalendarRepository, window: DateWindow,
    calendars: List<CalendarRow>, accounts: List<Account>, states: List<SyncState>, refreshRequest: Int) {
    for (calendar in calendars) {
        val account = accounts.firstOrNull { it.key == calendar.accountKey && it.msalId != null && it.state != AccountState.SIGN_IN_NEEDED } ?: continue
        val state = states.find { it.accountId == calendar.accountKey && it.calendarId == calendar.id }
        if (state?.freeBusyUnavailable == true) continue
        // A refresh discards viewport-only coverage and retries failed requests at the same position.
        key(account.key, account.msalId, calendar.id, state?.lastFullSyncAt, refreshRequest) {
            var previous by remember { mutableStateOf<DateWindow?>(null) }
            LaunchedEffect(window, state?.windowStart, state?.windowEnd) {
                if (missingMonthRanges(window, state, previous).isEmpty()) return@LaunchedEffect
                delay(250)
                if (repository.cacheMonthRange(calendar, account.msalId!!, window, previous)) previous = window
            }
        }
    }
}
