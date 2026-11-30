package at.sw.bettercalendarm365

import android.app.Application
import androidx.room.Room
import at.sw.bettercalendarm365.data.MIGRATION_REMINDERS
import at.sw.bettercalendarm365.reminders.refreshCalendarSurfaces
import at.sw.bettercalendarm365.data.MIGRATION_1_2
import at.sw.bettercalendarm365.auth.MsalAccounts
import at.sw.bettercalendarm365.data.CalendarDatabase
import at.sw.bettercalendarm365.data.CalendarRepository
import at.sw.bettercalendarm365.graph.GraphClient

open class CalendarApplication : Application() {
    val auth by lazy { MsalAccounts(this) }
    val db by lazy {
        Room.databaseBuilder(this, CalendarDatabase::class.java, "calendar.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_REMINDERS).build()
    }
    open val repository: CalendarRepository by lazy {
        CalendarRepository(db, auth, GraphClient()) { refreshCalendarSurfaces(this) }
    }
}
