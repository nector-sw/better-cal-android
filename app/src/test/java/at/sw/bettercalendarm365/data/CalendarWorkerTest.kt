package at.sw.bettercalendarm365.data

import androidx.room.Room
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.graph.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class WorkerApplication : CalendarApplication() {
    lateinit var fixture: CalendarRepository
    override val repository get() = fixture
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = WorkerApplication::class)
class CalendarWorkerTest {
    @Test fun intervalChangesUpdateTheSameWorkAndOffCancelsItAcrossStartup() {
        val app = RuntimeEnvironment.getApplication()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val manager = androidx.work.WorkManager.getInstance(app)
        fun jobs() = manager.getWorkInfosForUniqueWork("calendar-sync").get().filterNot { it.state.isFinished }
        CalendarWorker.schedule(app)
        val initial = jobs().single()
        assertEquals(30L, initial.periodicityInfo!!.repeatIntervalMillis / 60000)
        for (minutes in listOf(15, 60, 30)) {
            CalendarWorker.setInterval(app, minutes)
            assertEquals(minutes, CalendarWorker.interval(app))
            val updated = jobs().single()
            assertEquals(initial.id, updated.id)
            assertEquals(minutes.toLong(), updated.periodicityInfo!!.repeatIntervalMillis / 60000)
        }
        CalendarWorker.setInterval(app, 0)
        CalendarWorker.schedule(app)
        assertEquals(0, CalendarWorker.interval(app))
        assertTrue(jobs().isEmpty())
        CalendarWorker.setInterval(app, 15)
        assertEquals(1, jobs().size)
    }

    @Test fun silentSuccessAndInteractionRequiredBothFinishWork() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as WorkerApplication
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            db.dao().insert(Account("a", "Lab", "", "lab.example", msalId = "fixture", state = AccountState.SIGNED_IN))
            var required = false
            var calls = 0
            val auth = object : AccountAuth {
                override suspend fun silent(account: Account, forceRefresh: Boolean): Access {
                    calls++
                    if (required) throw SignInNeeded()
                    return Access("test", 1L)
                }
                override suspend fun forget(key: String) = error("unexpected")
                override suspend fun signOut(account: Account) = error("unexpected")
            }
            val service = object : CalendarService by GraphClient() {
                override suspend fun getSchedule(token: String, addresses: List<String>, from: java.time.Instant, until: java.time.Instant):
                    List<PersonSchedule> = error("Unexpected schedule request")
                override suspend fun me(token: String) = GraphUser("a", "test@lab.example")
                override suspend fun calendars(token: String) = CalendarListing(listOf(GraphCalendar("one", "Team")),
                    "one", DiscoveryReport(ListingCount(1), ListingCount(0), emptyMap()))
                override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow, allowSchedule: Boolean, include: (Event) -> Boolean) = emptyList<Event>()
            }
            app.fixture = CalendarRepository(db, auth, service)
            suspend fun runWorker() = TestListenableWorkerBuilder<CalendarWorker>(app).build().doWork()
            assertEquals(ListenableWorker.Result.success(), runWorker())
            assertNotNull(db.events().state("a","one")?.lastFullSyncAt)
            required = true
            assertEquals(ListenableWorker.Result.success(), runWorker())
            assertEquals(AccountState.SIGN_IN_NEEDED, db.dao().account("a")?.state)
            assertEquals(ListenableWorker.Result.success(), runWorker())
            assertEquals(2, calls)
        } finally { db.close() }
    }
}
