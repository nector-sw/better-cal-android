package at.sw.bettercalendarm365.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import at.sw.bettercalendarm365.data.CalendarRepository
import at.sw.bettercalendarm365.data.Entry
import java.time.ZoneId
import at.sw.bettercalendarm365.data.Event

internal fun eventIntent(context: Context, event: Event) = Intent(context, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    .putExtra("account", event.accountId).putExtra("calendar", event.calendarId).putExtra("event", event.eventId)

internal fun Intent.eventAddress(): List<String>? =
    listOfNotNull(getStringExtra("account"), getStringExtra("calendar"), getStringExtra("event")).takeIf { it.size == 3 }

@Composable
internal fun LinkedEvent(repository: CalendarRepository, address: List<String>, close: () -> Unit) {
    key(address) {
        val detail by produceState<Entry?>(null, address) {
            repository.detail(address[0], address[1], address[2]).collect {
                if (it == null) close() else value = it
            }
        }
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                detail?.let { DetailRoute(repository, it, ZoneId.systemDefault(), connected(), back = close) }
            }
        }
    }
}
