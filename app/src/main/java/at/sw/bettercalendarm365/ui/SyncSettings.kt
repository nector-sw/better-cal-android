package at.sw.bettercalendarm365.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*

@Composable internal fun SyncSettingsSection(
    repository: CalendarRepository = (LocalContext.current.applicationContext as CalendarApplication).repository,
) {
    val context = LocalContext.current
    val owner = LocalActivity.current as ComponentActivity
    val actions = remember(owner) { ViewModelProvider(owner)[AccountActions::class.java] }
    val stats by repository.cacheStats.collectAsStateWithLifecycle(null)
    val accounts by repository.accounts.collectAsStateWithLifecycle(emptyList())
    val states by repository.states.collectAsStateWithLifecycle(emptyList())
    var interval by remember { mutableIntStateOf(CalendarWorker.interval(context)) }
    SyncSettingsContent(interval, stats, actions.busy, accounts.any { it.lastError != null } || states.any { it.lastError != null },
        online = connected(), onInterval = {
            CalendarWorker.setInterval(context, it)
            interval = it
        }, onSync = { clear -> actions.run { repository.fullSync(clearCache = clear) } })
}

@Composable internal fun SyncSettingsContent(interval: Int, stats: CacheStats?, busy: Boolean, hasError: Boolean,
    onInterval: (Int) -> Unit, onSync: (clearCache: Boolean) -> Unit, zone: ZoneId = ZoneId.systemDefault(), online: Boolean = true) {
    val locale = LocalConfiguration.current.locales[0]
    var confirm by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.sync_heading), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.sync_interval), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalendarWorker.intervals.forEach { minutes ->
                FilterChip(interval == minutes, { onInterval(minutes) }, label = {
                    Text(if (minutes == 0) stringResource(R.string.sync_off) else stringResource(R.string.minutes, minutes))
                })
            }
        }
        OutlinedButton({ onSync(false) }, enabled = online && !busy) { Text(stringResource(R.string.sync_full_now)) }
        TextButton({ confirm = true }, enabled = online && !busy) { Text(stringResource(R.string.sync_clear)) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (hasError) Text(stringResource(R.string.partial_sync), color = MaterialTheme.colorScheme.error)
        HorizontalDivider()
        Text(stringResource(R.string.cache_heading), style = MaterialTheme.typography.titleSmall)
        if (stats != null) {
            Text(stringResource(R.string.cache_counts, stats.events, stats.calendars))
            val range = if (stats.windowStart != null && stats.windowEnd != null)
                dateLabel(LocalDate.parse(stats.windowStart), locale) + " – " + dateLabel(LocalDate.parse(stats.windowEnd).minusDays(1), locale)
            else stringResource(R.string.cache_no_range)
            Text(stringResource(R.string.cache_range, range))
            val last = stats.lastFullSyncAt?.let {
                val local = Instant.ofEpochMilli(it).atZone(zone)
                dateLabel(local.toLocalDate(), locale) + " · " + local.format(hourFormat)
            } ?: stringResource(R.string.cache_never)
            Text(stringResource(R.string.cache_last_full, last))
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(stringResource(R.string.sync_clear)) },
        text = { Text(stringResource(R.string.sync_clear_question)) },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton({ confirm = false; onSync(true) }, enabled = online && !busy) { Text(stringResource(R.string.sync_clear)) } })
}
