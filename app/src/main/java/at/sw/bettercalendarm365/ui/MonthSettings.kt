package at.sw.bettercalendarm365.ui

import androidx.compose.runtime.*
import at.sw.bettercalendarm365.data.*
import kotlinx.coroutines.delay

@Composable internal fun CacheMonthRange(repository: CalendarRepository, window: DateWindow,
    calendars: List<CalendarRow>, accounts: List<Account>, states: List<SyncState>, refreshRequest: Int, retryRequest: Int): Boolean {
    var anyFailed = false
    for (calendar in calendars) {
        val account = accounts.firstOrNull { it.key == calendar.accountKey && it.msalId != null && it.state != AccountState.SIGN_IN_NEEDED } ?: continue
        val state = states.find { it.accountId == calendar.accountKey && it.calendarId == calendar.id }
        if (state?.freeBusyUnavailable == true) continue
        // A refresh discards viewport-only coverage and retries failed requests at the same position.
        val failed = key(account.key, account.msalId, calendar.id, state?.lastFullSyncAt, refreshRequest) {
            var previous by remember { mutableStateOf<DateWindow?>(null) }
            var failed by remember(window, state?.windowStart, state?.windowEnd) { mutableStateOf(false) }
            LaunchedEffect(window, state?.windowStart, state?.windowEnd, retryRequest) {
                if (missingMonthRanges(window, state, previous).isEmpty()) return@LaunchedEffect
                delay(250)
                val result = repository.cacheMonthRange(calendar, account.msalId!!, window, previous)
                failed = result == ViewportResult.Failed
                if (result == ViewportResult.Loaded) previous = window
            }
            failed
        }
        if (failed) anyFailed = true
    }
    return anyFailed
}
