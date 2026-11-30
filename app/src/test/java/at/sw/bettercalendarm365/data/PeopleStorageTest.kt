package at.sw.bettercalendarm365.data

import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.graph.GraphClient
import java.time.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

internal inline fun <T> CalendarDatabase.useDatabase(action: (CalendarDatabase) -> T): T =
    try { action(this) } finally { close() }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleStorageTest {
    @Test fun columnsSurviveReopenAndAccountRemovalOnlyCascadesItsOwnPeopleAndMemberships() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val file = "people-test.db"
        fun open() = Room.databaseBuilder(app, CalendarDatabase::class.java, file).build()
        app.deleteDatabase(file)
        val address = "team@lab.example"
        val id = "person:$address"
        val a = "a" to id
        val b = "b" to id
        try {
            open().useDatabase { db ->
                val repo = CalendarRepository(db, app.auth, GraphClient())
                for (key in listOf("a", "b")) {
                    db.dao().insert(Account(key, key, "", "lab.example"))
                    repo.addPerson(key, Contact(address))
                }
                db.columns().save(0, "Alpha", setOf(a), "Calendar")
                db.columns().save(null, "Beta", setOf(b), "Calendar")
                val columns = db.columns().columns().first()
                assertEquals(setOf(a, b), columnKeys(columns, null, setOf(a, b)))
                assertEquals(setOf(a), columnKeys(columns, columns.first().column.id, setOf(a, b)))
                db.columns().move(columns.last().column.id, -1)
                db.columns().save(columns.first().column.id, "New name", setOf(a), "Calendar")
            }
            open().useDatabase { db ->
                val repo = CalendarRepository(db, app.auth, GraphClient())
                val columns = db.columns()
                assertEquals(listOf("Beta", "New name"), columns.columns().first().map { it.column.name })
                repo.remove("a")
                assertTrue(repo.calendars("a").first().isEmpty())
                assertTrue(repo.calendars("b").first().single().isPerson)
                assertEquals(setOf(b), columnKeys(columns.columns().first(), null, setOf(a, b)))
                columns.delete(columns.columns().first().last().column.id)
                repo.removePerson("b", id)
                assertTrue(columns.columns().first().single().members.isEmpty())
            }
        } finally { app.deleteDatabase(file) }
        Unit
    }

    @Test fun busyRowsStayInCalendarButNeverMatchSearch() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val cal = personCalendar("a", Contact("team@lab.example"))
            db.dao().insert(Account("a", "Team", "", "lab.example"))
            db.dao().insertCalendars(listOf(cal))
            val day = LocalDate.of(2026, 5, 12)
            val w = DateWindow(day, day.plusDays(1), ZoneOffset.UTC)
            val event = Event("a", cal.id, "busy", w.start.toEpochMilli(), w.end.toEpochMilli(),
                subject = "Belegt", searchText = "belegt", bodySearchText = "belegt", isFreeBusy = true)
            db.events().put(listOf(event, event.copy(eventId = "normal", isFreeBusy = false)))
            assertEquals(2, db.events().entries(w).first().size)
            assertFalse(EventSearch.matches(event, listOf("belegt"), true))
            for (body in listOf(true, false)) assertEquals("normal", db.events().search("Belegt", body, w, w.start).first().single().event.eventId)
        }
    }
}
