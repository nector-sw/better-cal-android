package at.sw.bettercalendarm365.data

import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.auth.Access
import at.sw.bettercalendarm365.auth.AccountAuth
import at.sw.bettercalendarm365.graph.CalendarService
import at.sw.bettercalendarm365.graph.GraphClient
import java.io.IOException
import java.time.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MonthCacheTest {
    @Test fun outOfRangeNavigationPopulatesRoomAndOnlyFetchesTheNewEdge() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val window = DateWindow(LocalDate.of(2028, 11, 6), LocalDate.of(2029, 3, 5), ZoneOffset.UTC)
        val calendar = CalendarRow("lab", "team", "Team", null, true, true, true)
        val account = Account("lab", "Lab", "", "lab.example", state = AccountState.SIGNED_IN, msalId = "fixture")
        val state = SyncState("lab", "team", "2025-11-30", "2027-12-01")
        val requests = mutableListOf<DateWindow>()
        val caller = Thread.currentThread()
        var fail = false
        val auth = object : AccountAuth by app.auth {
            override suspend fun silent(account: Account, forceRefresh: Boolean) = Access("fixture", 100)
        }
        val graph = object : CalendarService by GraphClient() {
            override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow,
                allowSchedule: Boolean, include: (Event) -> Boolean): List<Event> {
                assertNotSame(caller, Thread.currentThread())
                requests += window
                if (fail) throw IOException()
                val start = window.start.toEpochMilli()
                return listOf(Event(calendar.accountKey, calendar.id, window.first.toString(), start, start + 3600000))
            }
        }
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(calendar))
            db.events().save(state)
            val repo = CalendarRepository(db, auth, graph)
            assertEquals(ViewportResult.Skipped, repo.cacheMonthRange(calendar, "old", window, null))
            assertEquals(ViewportResult.Loaded, repo.cacheMonthRange(calendar, "fixture", window, null))
            val shifted = window.copy(first = window.first.plusWeeks(1), until = window.until.plusWeeks(1))
            assertEquals(ViewportResult.Loaded, repo.cacheMonthRange(calendar, "fixture", shifted, window))
            assertEquals(ViewportResult.Loaded, repo.cacheMonthRange(calendar, "fixture", shifted, shifted))
            assertEquals(listOf(window, shifted.copy(first = window.until)), requests)
            assertEquals(state, db.events().state("lab", "team"))
            fail = true
            assertEquals(ViewportResult.Failed, repo.cacheMonthRange(calendar, "fixture", window, null))
            val entries = repo.entries(window.copy(until = shifted.until)).first()
            assertEquals(setOf(window.first, window.until).map { it.toString() }.toSet(), entries.map { it.event.eventId }.toSet())
        } finally {
            db.close()
        }
    }
}
