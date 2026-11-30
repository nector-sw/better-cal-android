package at.sw.bettercalendarm365

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import at.sw.bettercalendarm365.data.MIGRATION_2_3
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
    open val repository: CalendarRepository by lazy {
        val db = Room.databaseBuilder(this, CalendarDatabase::class.java, "calendar.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
        CalendarRepository(db, auth, GraphClient(), online = {
            getSystemService(ConnectivityManager::class.java).calendarOnline()
        })
    }
}
