package at.sw.bettercalendarm365.data

import androidx.room.Room
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.core.AccountInput
import at.sw.bettercalendarm365.graph.*
import com.microsoft.identity.client.AcquireTokenSilentParameters
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.exception.MsalDeclinedScopeException
import com.microsoft.identity.client.exception.MsalUiRequiredException
import java.time.*
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CalendarRepositoryTest {
    private lateinit var db: CalendarDatabase
    private lateinit var auth: AccountAuth
    private lateinit var service: CalendarService
    private var reminder: Int? = null
    private lateinit var repo: CalendarRepository
    private val removed = mutableListOf<String>()
    private val forgotten = mutableListOf<String>()
    private val tokens = mutableListOf<Boolean>()
    private val requests = mutableListOf<String>()
    private val rejected = mutableSetOf<String>()
    private var failSignOut = false
    private var failForget = false
    private var needsUi = false
    private var now = Instant.parse("2026-05-12T10:00:00Z")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
        override fun instant(): Instant = now
    }
    private var eventIds = listOf("a", "b")
    private val windows = mutableListOf<Pair<String, DateWindow>>()
    private var failingCalendar: String? = null
    private var unavailable = false
    private var personClient: GraphClient? = null
    private var failFull = false
    private var calendarChallenge: String? = null
    private val claimsReceived = mutableListOf<String?>()
    private var hiddenColumns = emptySet<Long>()
    private var connected = true
    private var afterChange: suspend () -> Unit = {}
    private var failGraph = false
    private var remote = listOf(GraphCalendar("one", "Default"), GraphCalendar("two", "Team"))

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CalendarDatabase::class.java)
            .allowMainThreadQueries().build()
        auth = object : AccountAuth {
            override suspend fun silent(account: Account, forceRefresh: Boolean): Access {
                tokens.add(forceRefresh)
                claimsReceived.add(account.pendingClaims)
                if (needsUi || (forceRefresh && "ui" in rejected)) throw MsalUiRequiredException("no_tokens_found", "fixture")
                return Access(if (forceRefresh) "fresh" else "cached", 12345L,
                    if (forceRefresh) listOf("Calendars.Read.Shared", "User.Read") else listOf("User.Read"))
            }
            override suspend fun signOut(account: Account) {
                removed.add(account.msalId!!)
                check(!failSignOut)
            }
            override suspend fun forget(key: String) {
                forgotten.add(key)
                check(!failForget)
            }
        }
        service = object : CalendarService by GraphClient() {
            override suspend fun getSchedule(token: String, addresses: List<String>, from: Instant, until: Instant) =
                addresses.also { require(it.size <= 8 && it.all(::validAddress)) }.map { PersonSchedule(it, listOf(BusyBlock(from, from.plusSeconds(900), "tentative"))) }
            override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow, allowSchedule: Boolean, include: (Event) -> Boolean): List<Event> {
                if (calendar.isPerson && unavailable && allowSchedule) throw FreeBusyUnavailable()
                windows.add(calendar.id to window)
                if (calendar.isPerson) personClient?.let { return it.calendarView(token, calendar, window, allowSchedule, include) }
                if (token == "cached") calendarChallenge?.let { throw GraphFailure(401, it) }
                if (token == "fresh" && "bare" in rejected) throw GraphFailure(401)
                if (failFull && window == DateWindow.full(LocalDate.now(clock), clock.zone)) throw IOException()
                if (calendar.id == failingCalendar) throw IOException()
                return eventIds.map { Event(calendar.accountKey, calendar.id, it, now.toEpochMilli(), now.plusSeconds(3600).toEpochMilli(), searchText = "test", reminder = reminder) }.filter(include)
            }
            override suspend fun me(token: String): GraphUser {
                requests.add("me/$token")
                return GraphUser("profile", "test@lab.example", "Test")
            }
            override suspend fun calendars(token: String): CalendarListing {
                requests.add("calendars/$token")
                if (token in rejected) throw GraphFailure(401)
                if (failGraph) throw IOException("private response detail")
                return CalendarListing(remote, "one", DiscoveryReport(ListingCount(remote.size), ListingCount(0), emptyMap()))
            }
        }
        repo = CalendarRepository(db, auth, service, clock, onCalendarsChanged = { afterChange() }, hiddenColumnIds = { hiddenColumns }, online = { connected })
    }

    @After fun close() = db.close()

    private suspend fun add(label: String): String {
        repo.add(AccountInput(label, UUID.randomUUID().toString(), "lab.example"))
        return repo.accounts.first().single { it.label == label }.key
    }

    private suspend fun signIn(key: String) = repo.signIn(key) { Identity("identity", "test@lab.example", 1000L) }

    @Test fun manualSyncFetchesFullWindowForEverySelectedCalendarAgain() = runBlocking {
        val key = add("Lab")
        signIn(key)
        repo.addPerson(key, Contact("desk@lab.example"))
        windows.clear()
        repo.fullSync()
        val full = DateWindow.full(LocalDate.now(clock), clock.zone)
        assertEquals(listOf("one", "person:desk@lab.example"), windows.map { it.first }.sorted())
        assertTrue(windows.all { it.second == full })
        assertEquals(CacheStats(4, 3, full.first.toString(), full.until.toString(), clock.millis()), repo.cacheStats.first())
    }

    @Test fun clearCachePreservesPeopleAndColumnMembershipAndRefreshes() = runBlocking {
        val key = add("Lab")
        signIn(key)
        val saved = Contact("desk@lab.example", "Desk")
        repo.addPerson(key, saved)
        repo.columns.create("Team", "Default")
        val columns = repo.columns.columns().first()
        val calendars = repo.calendars(key).first()
        val stats = repo.cacheStats.first()
        val states = repo.states.first()
        failGraph = true
        repo.fullSync(clearCache = true)
        assertEquals(stats, repo.cacheStats.first())
        assertEquals(states, repo.states.first())
        assertEquals(calendars, repo.calendars(key).first())
        assertEquals(columns, repo.columns.columns().first())
        assertEquals(listOf(saved), repo.attendeeContacts(key).first())
        assertEquals(key, repo.accounts.first().single().key)
        failGraph = false
        eventIds = listOf("new")
        repo.fullSync(clearCache = true)
        assertEquals(2, repo.cacheStats.first().events)
    }

    @Test fun manualSyncPreservesFailedCalendarsAndOnlyReconcilesCommittedEvents() = runBlocking {
        val key = add("Lab")
        signIn(key)
        repo.select(key, "two", true)
        val previous = db.events().state(key, "two")!!
        val window = DateWindow.full(LocalDate.now(clock), clock.zone)
        val snapshots = mutableListOf<Set<Pair<String, String>>>()
        afterChange = { snapshots += repo.entries(window).first().map { it.event.calendarId to it.event.eventId }.toSet() }
        failingCalendar = "two"
        eventIds = listOf("b", "new")
        now = now.plusSeconds(60)
        val expected = setOf("one" to "b", "one" to "new", "two" to "a", "two" to "b")
        for (clear in listOf(false, true)) {
            snapshots.clear()
            repo.fullSync(clear)
            assertEquals(listOf(expected), snapshots)
            assertEquals(previous.copy(lastError = "io_error"), db.events().state(key, "two"))
        }
        windows.clear()
        connected = false
        repo.fullSync(true)
        connected = true
        db.dao().update(db.dao().account(key)!!.copy(state = AccountState.SIGN_IN_NEEDED))
        repo.fullSync(true)
        assertTrue(windows.isEmpty())
        assertEquals(expected, repo.entries(window).first().map { it.event.calendarId to it.event.eventId }.toSet())
    }

    @Test fun clearCachePreservesSnoozeWhenTheSameEventReturns() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as at.sw.bettercalendarm365.CalendarApplication
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).setNotificationsEnabled(true)
        val snoozes = app.getSharedPreferences("reminder_snoozes", android.content.Context.MODE_PRIVATE)
        val repository = CalendarRepository(app.db, auth, service, clock,
            onCalendarsChanged = { at.sw.bettercalendarm365.reminders.reconcileReminders(app) })
        eventIds = listOf("later")
        now = Instant.now().plusSeconds(180)
        reminder = 4
        app.db.dao().insert(Account("lab", "Lab", "", "lab.example", msalId = "fixture", state = AccountState.SIGNED_IN))
        repository.fullSync()
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        val key = manager.activeNotifications.single().tag
        at.sw.bettercalendarm365.reminders.reconcileReminders(app, at.sw.bettercalendarm365.reminders.SNOOZE, key)
        val due = snoozes.getLong(key, 0)
        assertTrue(due > System.currentTimeMillis())
        repository.fullSync(clearCache = true)
        assertEquals(due, snoozes.getLong(key, 0))
    }

    @Test fun autoAssignmentUsesFirstVisibleColumn() = runBlocking {
        val key = add("Lab")
        signIn(key)
        val second = repo.columns.create("Second", "First")
        hiddenColumns = setOf(repo.columns.columns().first().first().column.id)
        repo.select(key, "two", true)
        assertTrue(key to "two" in repo.columns.columns().first().single { it.column.id == second }.keys)
    }

    @Test fun viewportFailuresAreLocalAndUnavailablePersonLosesOnlyTheirRows() = runBlocking {
        val key = add("Lab")
        signIn(key)
        repo.addPerson(key, Contact("desk@lab.example"))
        val person = repo.calendars(key).first().single { it.isPerson }
        val future = DateWindow.near(LocalDate.now(clock).plusYears(2), clock.zone)
        failingCalendar = person.id
        assertEquals(ViewportResult.Failed, repo.cacheMonthRange(person, "identity", future, null))
        assertEquals(AccountState.SIGNED_IN, db.dao().account(key)!!.state)
        assertFalse(db.events().state(key, person.id)!!.freeBusyUnavailable)
        unavailable = true
        assertEquals(ViewportResult.Skipped, repo.cacheMonthRange(person, "identity", future, null))
        assertTrue(db.events().state(key, person.id)!!.freeBusyUnavailable)
        assertEquals(setOf("one"), repo.entries(DateWindow.near(LocalDate.now(clock), clock.zone)).first().map { it.event.calendarId }.toSet())
        assertNull(db.dao().account(key)!!.lastError)
    }

    @Test fun unavailablePersonHasNoStaleEventsOrPartialSyncErrorAndCanRecover() = runBlocking {
        val key = add("Lab")
        signIn(key)
        val contact = Contact("desk@lab.example")
        val id = personCalendar(key, contact).id
        repo.addPerson(key, contact)
        unavailable = true
        repo.refresh(key)
        val state = db.events().state(key, id)!!
        assertTrue(state.freeBusyUnavailable)
        assertNull(state.lastError)
        val window = DateWindow.near(LocalDate.now(clock), clock.zone)
        assertTrue(repo.entries(window).first().none { it.event.calendarId == id })
        assertTrue(repo.extend("test", false, window, DateWindow.full(LocalDate.now(clock), clock.zone)).complete)
        unavailable = false
        repo.refresh(key)
        assertFalse(db.events().state(key, id)!!.freeBusyUnavailable)
    }

    @Test fun personScheduleErrorsRetryNearWindowAndPreserveCachedEvents() = runBlocking {
        val key = add("Lab")
        signIn(key)
        val contact = Contact("desk@lab.example")
        val id = personCalendar(key, contact).id
        repo.addPerson(key, contact)
        val previous = requireNotNull(db.events().state(key, id))
        now = now.plus(Duration.ofDays(1))
        val full = DateWindow.full(LocalDate.now(clock), clock.zone)
        val near = DateWindow.near(LocalDate.now(clock), clock.zone)
        val errors = ArrayDeque(listOf("5006", "ErrorServerBusy"))
        personClient = GraphClient(http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val direct = request.method == "GET"
            val payload = if (direct) "{}" else """{"value":[{"scheduleId":"desk@lab.example",
                "error":{"responseCode":"${errors.removeFirst()}"}}]}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (direct) 403 else 200)
                .message("fixture").body(payload.toResponseBody()).build()
        }.build())
        windows.clear()
        repo.refresh(key)
        assertEquals(listOf(full, near), windows.filter { it.first == id }.map { it.second })
        assertEquals(previous.copy(lastError = "io_error"), db.events().state(key, id))
        assertEquals(eventIds.toSet(), repo.entries(near).first().filter { it.event.calendarId == id }.map { it.event.eventId }.toSet())
        personClient = null
        repo.refresh(key)
        assertEquals(full, windows.last { it.first == id }.second)
        assertNull(db.events().state(key, id)!!.lastError)
    }

    @Test fun deselectionDuringColumnSyncKeepsCalendarCacheEmpty() = runBlocking {
        val key = add("Lab")
        signIn(key)
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val service = object : CalendarService by GraphClient() {
            override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow,
                allowSchedule: Boolean, include: (Event) -> Boolean): List<Event> {
                entered.complete(Unit)
                finish.await()
                return listOf(Event(key, calendar.id, "late", now.toEpochMilli(), now.plusSeconds(60).toEpochMilli()))
            }
        }
        val repository = CalendarRepository(db, auth, service, clock)
        val column = repository.columns.create("Studio", "Column 1")
        val pending = launch { repository.select(key, "two", true, column) }
        try {
            withTimeout(5000) {
                entered.await()
                repository.select(key, "two", false, column)
                assertTrue(db.dao().isSelected(key, "two"))
                repository.select(key, "two", false, globalPicker = true)
            }
        } finally { finish.complete(Unit) }
        pending.join()
        assertNull(db.events().state(key, "two"))
        assertNull(db.events().detail(key, "two", "late").first())
        assertEquals(0, db.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM events WHERE calendarId='two'").use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun newSelectionsJoinFirstColumnAndMembershipOutlivesDiscoveryAndSignOut() = runBlocking {
        val key = add("Lab")
        signIn(key)
        repo.columns.save(0, "First", emptySet(), "Calendar")
        repo.columns.save(null, "Second", setOf(key to "one"), "Calendar")
        repo.select(key, "two", true)
        repo.addPerson(key, Contact("lab@team.example"))
        val firstKeys = setOf(key to "two", key to "person:lab@team.example")
        val original = remote
        remote = emptyList()
        repo.refresh(key)
        assertEquals(firstKeys, repo.columns.columns().first().first().keys)
        val second = repo.columns.columns().first().last()
        repo.columns.save(second.column.id, "Renamed", emptySet(), "Calendar")
        repo.signOut(key)
        assertTrue(repo.entries(DateWindow.near(LocalDate.now(clock), clock.zone)).first().isEmpty())
        remote = original
        signIn(key)
        val columns = repo.columns.columns().first()
        assertEquals(firstKeys, columns.first().keys)
        assertEquals(setOf(key to "one"), columns.last().keys)
        val unfiled = key to "two"
        repo.select(key, "two", true)
        repo.columns.save(columns.first().column.id, "First", firstKeys - unfiled, "Calendar")
        val selected = repo.selectedCalendars.first().map { it.accountKey to it.id }.toSet()
        assertTrue(unfiled in columnKeys(repo.columns.columns().first(), null, selected))
    }

    @Test fun personSurvivesDiscoveryAndFreeBusyCombinesOnlyOwnDefaultWithRequestedSchedules() = runBlocking {
        val key = add("Lab")
        signIn(key)
        repo.addPerson(key, Contact("desk@lab.example"))
        repo.refresh(key)
        assertTrue(repo.calendars(key).first().single { it.isPerson }.selected)
        assertTrue(windows.count { it.first == "person:desk@lab.example" } >= 2)
        val day = LocalDate.now(clock)
        val result = repo.freeBusy(key, listOf("DESK@lab.example", "desk@lab.example", "test@lab.example"), day)
        assertEquals(listOf("test@lab.example", "desk@lab.example"), result.map { it.address })
        assertEquals(2, result.first().blocks!!.size)
        assertEquals("tentative", result.last().blocks!!.single().status)
        repo.select(key, "one", false)
        assertNull(repo.freeBusy(key, emptyList(), day).single().blocks)
        val attendees = (1..10).map { "room$it@lab.example" } + "invalid"
        val mixed = repo.freeBusy(key, attendees, day).drop(1)
        assertEquals(attendees, mixed.map { it.address })
        assertTrue(mixed.dropLast(1).all { it.blocks != null })
        assertNull(mixed.last().blocks)
    }

    @Test fun syncMergesSelectionAndIsolatesIdenticalRemoteIdsByAccount() = runBlocking {
        val one = add("One")
        val two = add("Two")
        signIn(one)
        signIn(two)
        assertEquals(AccountState.SIGNED_IN, db.dao().account(one)?.state)
        assertEquals("test@lab.example", db.dao().account(one)?.upn)
        repo.select(one, "one", false)
        remote = listOf(GraphCalendar("one", "Renamed"))
        repo.refresh(one)
        val row = repo.calendars(one).first().single()
        assertEquals("Renamed", row.name)
        assertFalse(row.selected)
        assertEquals(2, repo.calendars(two).first().size)
        assertTrue(repo.calendars(two).first().first().selected)
        repo.remove(one)
        assertTrue(removed.isEmpty())
        assertEquals(listOf(one), forgotten)
        assertNull(db.dao().account(one))
        assertTrue(repo.calendars(one).first().isEmpty())
        assertEquals(two, repo.accounts.first().single().key)
    }

    @Test fun remindersRequireOwnOrWritableCalendarsAndExcludePeopleAndAvailability() = runBlocking {
        val key = add("Team")
        remote = listOf(GraphCalendar("own", "Own", owner = Owner(address = "TEST@lab.example")),
            GraphCalendar("shared", "Shared", owner = Owner(address = "other@lab.example")),
            GraphCalendar("unknown", "Unknown"),
            GraphCalendar("delegate", "Delegate", canEdit = true, owner = Owner(address = "other@lab.example")))
        signIn(key)
        for (calendar in remote) {
            repo.select(key, calendar.id, true)
            db.events().put(listOf(Event(key, calendar.id, "reminder", now.toEpochMilli(), now.plusSeconds(60).toEpochMilli(),
                subject = calendar.name, reminder = 0)))
        }
        repo.addPerson(key, Contact("desk@lab.example"))
        db.events().put(listOf(Event(key, "person:desk@lab.example", "person", clock.millis(), clock.millis()+1, reminder = 0),
            Event(key, "own", "busy", clock.millis(), clock.millis()+1, reminder = 0, isFreeBusy = true)))
        val rows = db.events().reminders(LocalDate.now(clock).toString(), clock.millis(), clock.millis() + 60_000, clock.millis() - 900_000)
        assertEquals(listOf("delegate", "own"), rows.map { it.calendarId }.sorted())
    }

    @Test fun allDayPlanningLimitsDatesByTheDeadlineIncludingLongOffsets() = runBlocking {
        val key = add("Lab")
        signIn(key)
        val today = LocalDate.now(clock)
        fun allDay(id: String, days: Long, offset: Int) = Event(key, "one", id, 0, 0, isAllDay = true,
            allDayStartDate = today.plusDays(days).toString(), allDayEndDate = today.plusDays(days + 1).toString(),
            reminder = offset)
        db.events().put(listOf(allDay("tomorrow", 1, 0), allDay("later", 4, 0), allDay("early", 4, 3 * 1440)))
        val rows = db.events().reminders(today.toString(), clock.millis(), clock.millis() + 2 * 86_400_000,
            clock.millis() - 900_000)
        assertEquals(setOf("early", "tomorrow"), rows.map { it.eventId }.toSet())
    }

    @Test fun scopesTrackInteractiveSilentAndRefreshedTokensEvenWhenGraphFails() = runBlocking {
        val key = add("Lab")
        suspend fun scopes() = db.dao().account(key)?.grantedScopes
        needsUi = true
        repo.signIn(key) { Identity("identity", "test@lab.example", 1000L, listOf("Calendars.ReadWrite.Shared")) }
        assertEquals("Calendars.ReadWrite.Shared", scopes())
        needsUi = false
        failGraph = true
        repo.refresh(key)
        assertEquals("User.Read", scopes())
        failGraph = false
        rejected.add("cached")
        repo.refresh(key)
        assertEquals("Calendars.Read.Shared, User.Read", scopes())
        repo.signOut(key)
        assertNull(scopes())
        assertNull(db.dao().account(key)?.discoveryReport)
    }

    @Test fun failedSyncKeepsSnapshotAndSignOutKeepsLoginHint() = runBlocking {
        val key = add("Test")
        assertEquals(AccountState.SIGN_IN_NEEDED, db.dao().account(key)?.state)
        signIn(key)
        val before = repo.calendars(key).first()
        failGraph = true
        repo.refresh(key)
        assertEquals(before, repo.calendars(key).first())
        assertEquals(AccountState.ERROR, db.dao().account(key)?.state)
        assertEquals("io_error", db.dao().account(key)?.lastError)
        needsUi = true
        repo.refresh(key)
        assertEquals(AccountState.SIGN_IN_NEEDED, db.dao().account(key)?.state)
        assertNull(db.dao().account(key)?.expiresAt)
        repo.signOut(key)
        val account = requireNotNull(db.dao().account(key))
        assertEquals("test@lab.example", account.upn)
        assertNull(account.msalId)
        assertNull(account.lastError)
        assertEquals(listOf("identity"), removed)
        assertTrue(repo.calendars(key).first().isEmpty())
    }

    private fun useDiscoveryGraph(respond: Response.Builder.(String) -> String) {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath.removePrefix("/v1.0")
            requests.add(path)
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
            val body = if (path == "/me") """{"id":"user","userPrincipalName":"user@lab.example"}"""
                else response.respond(path)
            response.body(body.toResponseBody()).build()
        }.build()
        repo = CalendarRepository(db, auth, GraphClient(http = http) { fail("Unexpected retry") }, clock)
        requests.clear()
    }

    @Test fun groupUnauthorizedReachesSessionWithItsClaims() = runBlocking {
        val key = add("Lab")
        signIn(key)
        val snapshot = db.dao().snapshot(key)
        val claims = """{"access_token":{"fixture":null}}"""
        val encoded = java.util.Base64.getEncoder().encodeToString(claims.toByteArray())
        rejected.add("ui")
        useDiscoveryGraph { path ->
            when (path) {
                "/me/calendar" -> """{"id":"one"}"""
                "/me/calendarGroups" -> """{"value":[{"id":"g"}]}"""
                "/me/calendarGroups/g/calendars" -> {
                    code(401).header("WWW-Authenticate", "Bearer claims=\"$encoded\"")
                    "{}"
                }
                else -> """{"value":[]}"""
            }
        }
        repo.refresh(key)
        assertEquals(listOf(false, true), tokens.takeLast(2))
        assertEquals(claims, claimsReceived.last())
        val account = requireNotNull(db.dao().account(key))
        assertEquals(claims, account.pendingClaims)
        assertEquals(AccountState.SIGN_IN_NEEDED, account.state)
        assertEquals(snapshot, db.dao().snapshot(key))
    }

    @Test fun unknownDefaultPreservesCachedDefaultAndSyncsGroupsAndEvents() = runBlocking {
        val key = add("Lab")
        signIn(key)
        for (missingId in listOf(false, true)) {
            useDiscoveryGraph { path ->
                when (path) {
                    "/me/calendars" -> if (missingId) """{"value":[]}""" else """{"value":[{"id":"one"}]}"""
                    "/me/calendar" -> {
                        if (!missingId) code(403)
                        """{"name":"No ID"}"""
                    }
                    "/me/calendarGroups" -> """{"value":[{"id":"g"}]}"""
                    "/me/calendarGroups/g/calendars" -> """{"value":[{"id":"group","name":"Updated $missingId"}]}"""
                    else -> """{"value":[]}"""
                }
            }
            repo.refresh(key)
            val account = requireNotNull(db.dao().account(key))
            assertEquals(AccountState.SIGNED_IN, account.state)
            assertTrue(account.discoveryReport.orEmpty().contains(if (missingId) "missing_id" else "HTTP 403"))
            val rows = db.dao().snapshot(key)
            assertEquals("one", rows.single { it.isDefault }.id)
            assertEquals("Updated $missingId", rows.single { it.id == "group" }.name)
            assertEquals("/me/calendars/one/calendarView", requests.last())
        }
    }

    @Test fun overBudgetThrottleStopsGroupRequestsAndRetainsAllCachedCalendars() = runBlocking {
        val key = add("Lab")
        signIn(key)
        repo.select(key, "one", false)
        db.dao().insertCalendars(listOf(CalendarRow(key, "team", "Team", null, false, false, false, groupId = "second")))
        val cached = db.dao().snapshot(key)
        val groups = "/me/calendarGroups"
        for (path in listOf("/me/calendars", "/me/calendar", groups, "$groups/first/calendars")) {
            for (status in listOf(429, 503)) {
                useDiscoveryGraph { request ->
                    when (request) {
                        path -> {
                            code(status).header("Retry-After", "31")
                            "{}"
                        }
                        "/me/calendar" -> """{"id":"one","name":"Default"}"""
                        groups -> """{"value":[{"id":"first"},{"id":"second"}]}"""
                        else -> """{"value":[]}"""
                    }
                }
                repo.refresh(key)
                assertEquals("requests after $status on $path", emptyList<String>(),
                    requests.dropWhile { it != path }.drop(1).filter { it.startsWith(groups) })
                assertTrue(requireNotNull(db.dao().account(key)?.discoveryReport).contains("HTTP $status"))
                assertEquals(cached, db.dao().snapshot(key))
            }
        }
    }

    @Test fun declinedScopesAreRecordedForInteractiveAndSilentFailures() = runBlocking {
        val key = add("Lab")
        val declined = MsalDeclinedScopeException(listOf("User.Read", "Calendars.ReadWrite"),
            listOf("Calendars.ReadWrite.Shared"), AcquireTokenSilentParameters.Builder().build())
        repo.signIn(key) { awaitInteractive { callback -> callback.onError(declined) } }
        suspend fun assertDeclined() {
            val account = requireNotNull(db.dao().account(key))
            assertEquals("Calendars.ReadWrite, User.Read", account.grantedScopes)
            assertNotEquals(AccountState.SIGNED_IN, account.state)
            assertEquals(declined.errorCode, account.lastError)
        }
        assertDeclined()
        assertNull(db.dao().account(key)?.msalId)
        signIn(key)
        val decliningAuth = object : AccountAuth by auth {
            override suspend fun silent(account: Account, forceRefresh: Boolean): Access = throw declined
        }
        repo = CalendarRepository(db, decliningAuth, GraphClient(), clock)
        repo.refresh(key)
        assertDeclined()
    }

    @Test fun groupOnlyCalendarRetainsSelectionAndFailedGroupReadKeepsSnapshot() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            repo = CalendarRepository(db, auth, GraphClient(server.url("/")))
            val key = add("One")
            fun enqueue(json: String) = server.enqueue(MockResponse.Builder().body(json).build())
            fun listing(groupName: String?, healthyName: String) {
                enqueue("""{"id":"user","userPrincipalName":"user@lab.example"}""")
                enqueue("""{"value":[{"id":"direct","name":"Direct","owner":{"address":"other@lab.example"}}]}""")
                enqueue("""{"id":"default"}""")
                enqueue("""{"value":[{"id":"team"},{"id":"healthy"}]}""")
                if (groupName == null) {
                    server.enqueue(MockResponse.Builder().code(404).body("""{"error":{"code":"ErrorItemNotFound"}}""").build())
                } else enqueue("""{"value":[{"id":"group-only","name":"$groupName","owner":{"address":"desk@lab.example"}}]}""")
                enqueue("""{"value":[{"id":"healthy","name":"$healthyName"}]}""")
                enqueue("""{"value":[]}""") // The default calendar is selected on discovery.
            }
            listing("Team", "Healthy")
            signIn(key)
            assertFalse(repo.calendars(key).first().single { it.id == "group-only" }.selected)
            enqueue("""{"value":[]}""")
            repo.select(key, "group-only", true)
            listing("Renamed", "Healthy")
            enqueue("""{"value":[]}""")
            repo.refresh(key)
            val calendar = repo.calendars(key).first().single { it.id == "group-only" }
            assertTrue(calendar.selected)
            assertEquals("Renamed", calendar.name)
            assertEquals("team", calendar.groupId)
            assertEquals(List(2) { "/me/calendarGroups/team/calendars/group-only/calendarView" },
                List(16) { server.takeRequest().url.encodedPath }.filter { it.endsWith("/group-only/calendarView") })

            listing(null, "Updated")
            enqueue("""{"value":[]}""")
            repo.refresh(key)
            val account = requireNotNull(db.dao().account(key))
            assertNull(account.lastError)
            val rows = repo.calendars(key).first()
            assertEquals(calendar, rows.single { it.id == "group-only" })
            assertEquals(setOf("direct", "group-only"), rows.filter { it.hasExternalOwner }.map { it.id }.toSet())
            assertEquals("Updated", rows.single { it.id == "healthy" }.name)
            assertEquals(DiscoveryReport(ListingCount(1), ListingCount(2), mapOf(
                "team" to ListingCount(0, error = "HTTP 404 · ErrorItemNotFound"),
                "healthy" to ListingCount(1)), shared = 2), Json.decodeFromString<DiscoveryReport>(account.discoveryReport!!))
        }
    }

    @Test fun incompletePrimaryOrGroupIndexDoesNotDeleteAnyCalendar() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            repo = CalendarRepository(db, auth, GraphClient(server.url("/")))
            val key = add("Lab")
            fun enqueue(body: String) = server.enqueue(MockResponse.Builder().body(body).build())
            fun profile() = enqueue("""{"id":"user","userPrincipalName":"user@lab.example"}""")
            val default = """{"id":"default"}"""
            val empty = """{"value":[]}"""
            profile()
            enqueue("""{"value":[{"id":"direct","name":"Direct"}]}""")
            enqueue(default)
            enqueue("""{"value":[{"id":"g"}]}""")
            enqueue("""{"value":[{"id":"group","name":"Team"}]}""")
            enqueue(empty) // Default calendarView.
            signIn(key)
            for (failed in listOf("primary", "groups")) {
                profile()
                fun index(name: String) {
                    if (name == failed) {
                        enqueue("""{"value":[],"@odata.nextLink":"${server.url("/page2")}"}""")
                        server.enqueue(MockResponse.Builder().code(403).build())
                    } else enqueue(empty)
                }
                index("primary")
                enqueue(default)
                index("groups")
                enqueue(empty)
                repo.refresh(key)
                assertEquals(setOf("direct", "group", "default"), repo.calendars(key).first().map { it.id }.toSet())
            }
            profile()
            enqueue(empty)
            enqueue(default)
            enqueue(empty)
            enqueue(empty)
            repo.refresh(key)
            assertEquals("default", repo.calendars(key).first().single().id)
        }
    }

    @Test fun otherBindingChecksHomeIdAcrossClientIdsAndReleasesOnlyTheLastBinding() = runBlocking {
        val one = add("One")
        val two = add("Two")
        signIn(one)
        assertFalse(db.dao().hasOtherBinding(one, "identity"))
        signIn(two)
        assertNotEquals(db.dao().account(one)?.clientId, db.dao().account(two)?.clientId)
        assertTrue(db.dao().hasOtherBinding(one, "identity"))
        assertFalse(db.dao().hasOtherBinding(one, "different"))
        repo.signOut(one)
        assertTrue(removed.isEmpty())
        assertNull(db.dao().account(one)?.msalId)
        assertTrue(repo.calendars(one).first().isEmpty())
        assertFalse(db.dao().hasOtherBinding(two, "identity"))
        repo.signOut(two)
        assertEquals(listOf("identity"), removed)
    }

    @Test fun removeForgetsAndDeletesEvenWhenMsalSignOutFails() = runBlocking {
        val key = add("One")
        signIn(key)
        failSignOut = true
        repo.signOut(key)
        assertEquals(AccountState.ERROR, db.dao().account(key)?.state)
        assertEquals("identity", db.dao().account(key)?.msalId)
        assertTrue(repo.calendars(key).first().isNotEmpty())
        repo.remove(key)
        assertEquals(listOf("identity", "identity"), removed)
        assertEquals(listOf(key), forgotten)
        assertNull(db.dao().account(key))
        assertTrue(repo.calendars(key).first().isEmpty())
    }

    @Test fun removeDeletesTheRowIfConfigCleanupFails() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as at.sw.bettercalendarm365.CalendarApplication
        val manager = app.getSystemService(android.app.NotificationManager::class.java)!!
        val alarms = org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.AlarmManager::class.java)!!)
        org.robolectric.Shadows.shadowOf(manager).setNotificationsEnabled(true)
        val key = "removed"
        val calendar = CalendarRow(key, "c", "Team", null, true, true, true)
        app.db.dao().insert(Account(key, "Team", "", "lab.example", state = AccountState.SIGNED_IN, msalId = "fixture"))
        app.db.dao().insertCalendars(listOf(calendar))
        val start = System.currentTimeMillis() + 60_000
        val event = Event(key, "c", "now", start, start + 600_000, reminder = 2)
        app.db.events().put(listOf(event, event.copy(eventId = "later", reminder = 0)))
        var invalidations = 0
        val repository = CalendarRepository(app.db, auth, GraphClient(), onCalendarsChanged = {
            at.sw.bettercalendarm365.reminders.refreshCalendarSurfaces(app)
            invalidations++
        })
        fun reminderAlarms() = alarms.scheduledAlarms.count {
            org.robolectric.Shadows.shadowOf(it.operation).savedIntent.action == at.sw.bettercalendarm365.reminders.FIRE
        }
        at.sw.bettercalendarm365.reminders.reconcileReminders(app)
        assertEquals(1, manager.activeNotifications.size)
        assertEquals(1, reminderAlarms())
        failForget = true
        repository.remove(key)
        assertEquals(1, invalidations)
        assertEquals(listOf(key), forgotten)
        assertNull(app.db.dao().account(key))
        assertTrue(repository.calendars(key).first().isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(0, reminderAlarms())
    }

    @Test fun exportedCurrentSchemaMatchesTheDatabaseRoomCreates() {
        val sqlite = db.openHelper.readableDatabase
        val file = File("schemas/${CalendarDatabase::class.java.name}/${sqlite.version}.json")
        val schema = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
        assertEquals(sqlite.version, schema.getValue("version").jsonPrimitive.int)
        sqlite.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(cursor.getString(0), schema.getValue("identityHash").jsonPrimitive.content)
        }
    }

    @Test fun switchingIdentityReleasesOldIdentityAndClearsProfileAndCalendars() = runBlocking {
        val key = add("One")
        signIn(key)
        assertEquals("Test", db.dao().account(key)?.displayName)
        failGraph = true
        repo.signIn(key) { Identity("other", "other@lab.example", 1000L) }
        val account = requireNotNull(db.dao().account(key))
        assertEquals(listOf("identity"), removed)
        assertEquals("other", account.msalId)
        assertEquals("other@lab.example", account.upn)
        assertNull(account.displayName)
        assertTrue(repo.calendars(key).first().isEmpty())
    }

    @Test fun signInCancelledPreservesPreviousErrorAndState() = runBlocking {
        val key = add("One")
        failGraph = true
        signIn(key)
        val before = requireNotNull(db.dao().account(key))
        assertEquals("io_error", before.lastError)
        repo.signIn(key) { throw SignInCancelled() }
        assertEquals(before, db.dao().account(key))
    }

    @Test fun cancellingInteractiveWaitReleasesRepositoryMutexBeforeMsalResponds() = runBlocking {
        val key = add("One")
        val started = CompletableDeferred<AuthenticationCallback>()
        val job = launch { repo.signIn(key) { awaitInteractive { started.complete(it) } } }
        val callback = started.await()
        job.cancel()
        try {
            withTimeout(5000) { signIn(key) }
            assertTrue(job.isCompleted)
        } finally {
            callback.onCancel()
        }
        assertEquals(AccountState.SIGNED_IN, db.dao().account(key)?.state)
    }

    @Test fun unauthorizedCalendarReadRestartsFromProfileWithFreshToken() = runBlocking {
        val key = add("One")
        rejected.add("cached")
        signIn(key)
        assertEquals(listOf(false, true), tokens)
        assertEquals(listOf("me/cached", "calendars/cached", "me/fresh", "calendars/fresh"), requests)
        assertEquals(AccountState.SIGNED_IN, db.dao().account(key)?.state)
        assertEquals(2, repo.calendars(key).first().size)
    }

    @Test fun rejectedFreshTokenOrUiRequiredPreservesSnapshotAndRequiresSignIn() = runBlocking {
        val key = add("One")
        signIn(key)
        val snapshot = repo.calendars(key).first()
        for ((failure, code) in listOf("fresh" to "graph_http_401", "ui" to "no_tokens_found")) {
            rejected.clear()
            rejected.addAll(listOf("cached", failure))
            tokens.clear()
            repo.refresh(key)
            val account = requireNotNull(db.dao().account(key))
            assertEquals(listOf(false, true), tokens)
            assertEquals(AccountState.SIGN_IN_NEEDED, account.state)
            assertNull(account.expiresAt)
            assertEquals(code, account.lastError)
            assertEquals(snapshot, repo.calendars(key).first())
        }
    }

    @Test fun fullFailureStillPopulatesNearWindowAndRetriesFullNextTime() = runBlocking {
        val key = add("One")
        val today = LocalDate.now(clock)
        val near = DateWindow.near(today, clock.zone)
        val full = DateWindow.full(today, clock.zone)
        failFull = true
        signIn(key)
        assertEquals(listOf(full, near), windows.map { it.second })
        val state = requireNotNull(db.events().state(key, "one"))
        assertNull(state.lastFullSyncAt)
        assertEquals(now.toEpochMilli(), state.lastSyncAt)
        assertEquals("io_error", state.lastError)
        assertEquals(near.first.toString(), state.windowStart)
        assertEquals(eventIds, db.events().entries(near).first().map { it.event.eventId })
        failFull = false
        repo.sync()
        assertEquals(full, windows.last().second)
        assertNull(db.events().state(key, "one")?.lastError)
    }

    @Test fun bareUnauthorizedAfterRefreshRetainsOriginalChallenge() = runBlocking {
        val key = add("One")
        calendarChallenge = """{"access_token":{"fixture":null}}"""
        rejected.add("bare")
        signIn(key)
        assertEquals(AccountState.SIGN_IN_NEEDED, db.dao().account(key)?.state)
        repo.signIn(key) { assertEquals(calendarChallenge, it.pendingClaims); throw SignInCancelled() }
    }

    @Test fun rangeReplacementFailureIsolationAndCascades() = runBlocking {
        val key = add("One")
        signIn(key)
        val range = DateWindow.full(LocalDate.now(clock), clock.zone)
        suspend fun ids(cal: String) = db.events().entries(range).first().filter { it.event.calendarId == cal }.map { it.event.eventId }
        assertEquals(range, windows.single().second)
        repo.select(key, "two", true)
        assertEquals(range, windows.last().second)
        failingCalendar = "one"
        eventIds = listOf("b")
        repo.sync()
        assertEquals(listOf("a", "b"), ids("one"))
        assertEquals(listOf("b"), ids("two"))
        assertEquals("io_error", db.events().state(key, "one")?.lastError)
        assertEquals(DateWindow.near(LocalDate.now(clock), clock.zone), windows.last().second)
        failingCalendar = null
        now = now.plus(Duration.ofHours(24))
        repo.sync()
        assertEquals(DateWindow.full(LocalDate.now(clock), clock.zone), windows.last().second)
        assertNull(db.events().state(key, "one")?.lastError)
        repo.select(key, "one", false)
        suspend fun count() = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM events").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, count())
        remote = remote.filter { it.id != "two" }
        repo.refresh(key)
        assertEquals(0, count())
        repo.select(key, "one", true)
        assertEquals(1, count())
        repo.remove(key)
        assertEquals(0, count())
    }

    @Test fun extensionFetchesOnlyBothOuterBandsAndKeepsCache() = runBlocking {
        val key = add("One")
        signIn(key)
        val inner = DateWindow.full(LocalDate.now(clock), clock.zone)
        val outer = DateWindow.full(LocalDate.now(clock), clock.zone, 2)
        val before = db.events().entries(inner).first()
        eventIds = listOf("extra")
        val result = repo.extend("test", false, inner, outer)
        assertTrue(result.complete)
        assertEquals(setOf("extra"), result.entries.map { it.event.eventId }.toSet())
        assertEquals(listOf(outer.copy(until = inner.first), outer.copy(first = inner.until)), windows.takeLast(2).map { it.second })
        assertEquals(before, db.events().entries(inner).first())
    }

    @Test fun graphChallengeSurvivesUntilNextInteractiveSignIn() = runBlocking {
        val key = add("One")
        signIn(key)
        val claims = """{"access_token":{"fixture":null}}"""
        MockWebServer().use { server ->
            server.start()
            val encoded = java.util.Base64.getEncoder().encodeToString(claims.toByteArray())
            server.enqueue(MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Bearer claims=\"$encoded\"").build())
            repo = CalendarRepository(db, auth, GraphClient(server.url("/")), clock)
            rejected.add("ui")
            repo.refresh(key)
            assertEquals(claims, claimsReceived.last())
            assertEquals(AccountState.SIGN_IN_NEEDED, db.dao().account(key)?.state)
            repo.signIn(key) { assertEquals(claims, it.pendingClaims); throw SignInCancelled() }
        }
    }

    @Test fun insertionFailureRollsBackDeletionAndSignOutClearsEvents() = runBlocking {
        val key = add("One")
        signIn(key)
        val dbEvents = db.events()
        val window = DateWindow.full(LocalDate.now(clock), clock.zone)
        val before = dbEvents.entries(window).first()
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER reject_event BEFORE INSERT ON events
            WHEN NEW.eventId = 'reject' BEGIN SELECT RAISE(ABORT, 'fixture'); END""")
        eventIds = listOf("new", "reject")
        repo.sync()
        assertEquals(before, dbEvents.entries(window).first())
        assertNotNull(dbEvents.state(key, "one")?.lastError)
        repo.signOut(key)
        assertNull(dbEvents.state(key, "one"))
        db.openHelper.readableDatabase.query("SELECT count(*) FROM events").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    @Test fun calendarChallengeRetriesWithClaimsAndRetainsSnapshotWhenInteractionIsRequired() = runBlocking {
        val key = add("One")
        calendarChallenge = """{"access_token":{"fixture":null}}"""
        signIn(key)
        assertEquals(listOf(false, true), tokens)
        assertEquals(calendarChallenge, claimsReceived.last())
        val range = DateWindow.full(LocalDate.now(clock), clock.zone)
        val old = db.events().entries(range).first()
        assertEquals(2, old.size)
        rejected.add("ui")
        repo.sync()
        val account = requireNotNull(db.dao().account(key))
        assertEquals(AccountState.SIGN_IN_NEEDED, account.state)
        assertEquals(calendarChallenge, account.pendingClaims)
        assertEquals(old, db.events().entries(range).first())
        rejected.clear()
        calendarChallenge = null
        repo.signIn(key) {
            assertEquals(account.pendingClaims, it.pendingClaims)
            Identity("identity", "test@lab.example", 1000L)
        }
        assertNull(db.dao().account(key)?.pendingClaims)
        assertEquals(AccountState.SIGNED_IN, db.dao().account(key)?.state)
    }
}
