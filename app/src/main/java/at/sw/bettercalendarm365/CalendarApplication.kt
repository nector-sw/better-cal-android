package at.sw.bettercalendarm365

import android.app.Application
import androidx.room.Room
import at.sw.bettercalendarm365.data.MIGRATION_1_2
import at.sw.bettercalendarm365.auth.MsalAccounts
import at.sw.bettercalendarm365.data.CalendarDatabase
import at.sw.bettercalendarm365.data.CalendarRepository
import at.sw.bettercalendarm365.graph.GraphClient

open class CalendarApplication : Application() {
    val auth by lazy { MsalAccounts(this) }
    open val repository: CalendarRepository by lazy {
        val db = Room.databaseBuilder(this, CalendarDatabase::class.java, "calendar.db").addMigrations(MIGRATION_1_2, at.sw.bettercalendarm365.data.MIGRATION_PEOPLE).build()
        CalendarRepository(db, auth, GraphClient(statusLabel = { getString(at.sw.bettercalendarm365.data.availabilityLabel(it)) }))
    }
}
