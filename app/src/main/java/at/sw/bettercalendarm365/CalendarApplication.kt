package at.sw.bettercalendarm365

import at.sw.bettercalendarm365.ui.hiddenColumnIds
import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import at.sw.bettercalendarm365.data.availabilityLabel
import at.sw.bettercalendarm365.data.MIGRATION_3_4
import at.sw.bettercalendarm365.data.MIGRATION_2_3
import at.sw.bettercalendarm365.data.MIGRATION_5_6
import at.sw.bettercalendarm365.data.MIGRATION_4_5
import at.sw.bettercalendarm365.reminders.refreshCalendarSurfaces
import at.sw.bettercalendarm365.data.MIGRATION_1_2
import at.sw.bettercalendarm365.auth.MsalAccounts
import at.sw.bettercalendarm365.data.CalendarDatabase
import at.sw.bettercalendarm365.data.CalendarRepository
import at.sw.bettercalendarm365.graph.GraphClient

internal fun ConnectivityManager.calendarOnline(): Boolean {
    val network = getNetworkCapabilities(activeNetwork) ?: return false
    return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

open class CalendarApplication : Application() {
    val auth by lazy { MsalAccounts(this) }
    val db by lazy {
        Room.databaseBuilder(this, CalendarDatabase::class.java, "calendar.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
    }
    open val repository: CalendarRepository by lazy {
        CalendarRepository(db, auth, GraphClient(statusLabel = { getString(availabilityLabel(it)) }),
            onCalendarsChanged = {
                try {
                    refreshCalendarSurfaces(this)
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Room already contains the confirmed Graph mutation. The next sync retries the surfaces.
                    android.util.Log.w("Calendar", "Could not refresh reminders or widget")
                }
            }, hiddenColumnIds = { getSharedPreferences("ui_settings", MODE_PRIVATE).hiddenColumnIds() },
            online = { getSystemService(ConnectivityManager::class.java).calendarOnline() })
    }
}
