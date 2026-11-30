package at.sw.bettercalendarm365.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import at.sw.bettercalendarm365.data.*
import kotlinx.coroutines.delay

@Composable internal fun continuousMonthSetting(): Boolean {
    val prefs = LocalContext.current.getSharedPreferences("ui_settings", Context.MODE_PRIVATE)
    val setting by produceState(prefs.getBoolean("continuous_month", true), prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            value = prefs.getBoolean("continuous_month", true)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        value = prefs.getBoolean("continuous_month", true)
        awaitDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return setting
}

@Composable internal fun CacheMonthRange(repository: CalendarRepository, window: DateWindow,
    calendars: List<CalendarRow>, accounts: List<Account>, states: List<SyncState>) {
    for (calendar in calendars) {
        val account = accounts.firstOrNull { it.key == calendar.accountKey && it.msalId != null && it.state != AccountState.SIGN_IN_NEEDED } ?: continue
        val state = states.find { it.accountId == calendar.accountKey && it.calendarId == calendar.id }
        if (state?.freeBusyUnavailable == true) continue
        key(account.key, account.msalId, calendar.id, state?.lastFullSyncAt) {
            var previous by remember { mutableStateOf<DateWindow?>(null) }
            LaunchedEffect(window, state?.windowStart, state?.windowEnd) {
                if (missingMonthRanges(window, state, previous).isEmpty()) return@LaunchedEffect
                delay(250)
                if (repository.cacheMonthRange(calendar, account.msalId!!, window, previous)) previous = window
            }
        }
    }
}
