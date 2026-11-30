package at.sw.bettercalendarm365.data

import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.graph.*
import java.io.IOException
import java.time.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EventWriteTest {
    private val app = RuntimeEnvironment.getApplication() as CalendarApplication
    private val calendar = CalendarRow("a", "c/d", "Lab", null, true, true, true)
    private val account = Account("a", "Lab", "", "lab.example", upn = "owner@lab.example")
    private val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
    private val server = MockWebServer()
    private lateinit var repo: CalendarRepository
    private lateinit var graph: GraphClient
    private var surfaceUpdates = 0
    private var online = true
    private val auth = object : AccountAuth by app.auth {
        override suspend fun silent(account: Account, forceRefresh: Boolean) = Access("fixture", 1)
    }
    private val zone = ZoneId.of("Europe/Vienna")
    private val clock = Clock.fixed(Instant.parse("2026-06-01T09:00:00Z"), zone)
    private val draft = EventDraft(LocalDateTime.now(clock), subject = "Plan", teams = false)
    private val window = DateWindow.near(LocalDate.now(clock), zone)
    private fun event(title: String, organizer: Boolean = true, status: String = "none", type: String = "singleInstance") =
        """{"id":"e/f","subject":"$title","isOrganizer":$organizer,"type":"$type","organizer":{"emailAddress":{"address":"org@lab.example"}},
            "start":{"dateTime":"2026-06-01T09:00:00Z"},"end":{"dateTime":"2026-06-01T10:00:00Z"},"responseStatus":{"response":"$status"}}"""
    private fun enqueue(body: String) = server.enqueue(MockResponse.Builder().body(body).build())
    private suspend fun cached() = repo.entries(window).first().map { it.event }

    @Before fun setup() = runBlocking {
        server.start()
        graph = GraphClient(server.url("/"))
        repo = CalendarRepository(db, auth, graph, clock, onCalendarsChanged = { surfaceUpdates++ }) { online }
        db.dao().insert(account)
        db.dao().insertCalendars(listOf(calendar, calendar.copy(id = "read", canEdit = false)))
    }
    @After fun close() { server.close(); db.close() }

    @Test fun graphWritesUseWindowsZonesForBothTimesAndRecurrence() {
        for ((iana, windows) in mapOf("Europe/Vienna" to "W. Europe Standard Time",
            "America/Los_Angeles" to "Pacific Standard Time", "UTC" to "UTC")) {
            val body = draft.copy(repeat = RepeatRule("weekly")).write(ZoneId.of(iana), account).body!!
            for (field in listOf("start", "end"))
                assertEquals(windows, body.getValue(field).jsonObject.getValue("timeZone").jsonPrimitive.content)
            assertEquals(windows, body.getValue("recurrence").jsonObject.getValue("range").jsonObject
                .getValue("recurrenceTimeZone").jsonPrimitive.content)
        }
    }

    @Test fun requestShapesAndImmediateRoomChanges() = runBlocking {
        assertEquals(listOf(calendar), repo.writableCalendars.first())
        enqueue(event("Created"))
        assertTrue(repo.writeEvent(calendar, null, { a, _ -> draft.write(zone, a) }) { error("no mail") })
        val url = "/me/calendars/c%2Fd/events"
        val created = server.takeRequest()
        assertEquals(url, created.url.encodedPath)
        assertEquals("POST", created.method)
        assertEquals("Plan", Json.parseToJsonElement(created.body!!.utf8()).jsonObject["subject"]!!.jsonPrimitive.content)
        val original = cached().single()
        assertEquals("Created", original.subject)
        enqueue(event("Created"))
        enqueue(event("Renamed"))
        repo.writeEvent(calendar, original.eventId, { a, current ->
            EventDraft.from(original, zone).copy(subject = "Renamed").write(zone, a, original, current)
        }) { error("no mail") }
        assertEquals("GET", server.takeRequest().method)
        val patch = server.takeRequest()
        assertEquals("$url/e%2Ff", patch.url.encodedPath)
        assertEquals("PATCH", patch.method)
        assertEquals("""{"subject":"Renamed"}""", patch.body!!.utf8())
        assertEquals("Renamed", cached().single().subject)

        for (reply in Reply.entries) {
            val send = reply != Reply.Tentative
            enqueue(event("Meeting", false))
            server.enqueue(MockResponse.Builder().code(202).build())
            if (reply != Reply.Decline) enqueue(event("Meeting", false, reply.status))
            var confirmations = 0
            repo.writeEvent(calendar, original.eventId, { _, current -> replyWrite(current!!, reply, "Message", send) }) {
                confirmations++
                assertEquals(listOf("org@lab.example"), it.recipients)
                true
            }
            server.takeRequest()
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/me/events/e%2Ff/${reply.action}", request.url.encodedPath)
            assertEquals(if (send) """{"sendResponse":true,"comment":"Message"}""" else """{"sendResponse":false}""", request.body!!.utf8())
            assertEquals(if (send) 1 else 0, confirmations)
            if (reply != Reply.Decline) {
                assertEquals("GET", server.takeRequest().method)
                assertEquals(reply.status, cached().single().responseStatus)
            } else assertTrue(cached().isEmpty())
        }
        db.events().put(listOf(original))
        enqueue(event("Renamed"))
        server.enqueue(MockResponse.Builder().code(204).build())
        repo.writeEvent(calendar, original.eventId, { _, current -> deleteWrite(current!!) }) { error("no mail") }
        server.takeRequest()
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals(3 + Reply.entries.size, surfaceUpdates)
        assertEquals("$url/e%2Ff", delete.url.encodedPath)
        assertTrue(cached().isEmpty())
    }

    @Test fun seriesWriteRefreshesNearWindowWithoutStoringMaster() = runBlocking {
        enqueue(event("Series", type = "seriesMaster"))
        enqueue(event("Changed", type = "seriesMaster"))
        enqueue("""{"value":[${event("Changed occurrence", type = "occurrence")}]}""")
        val distant = window.until.plusMonths(1)
        enqueue("""{"value":[]}""")
        repo.writeEvent(calendar, "e/f", { a, current ->
            EventDraft.from(current!!, zone).copy(subject = "Changed").write(zone, a, current)
        }, focus = distant) { true }
        server.takeRequest()
        server.takeRequest()
        val refresh = server.takeRequest()
        assertTrue(refresh.url.encodedPath.endsWith("/calendarView"))
        assertEquals(window.start.toString(), refresh.url.queryParameter("startDateTime"))
        assertEquals(distant.atStartOfDay(zone).toInstant().toString(), server.takeRequest().url.queryParameter("startDateTime"))
        assertEquals("Changed occurrence", cached().single().subject)
    }

    @Test fun writeThrottleAndClaimsRefreshReuseSamePayload() = runBlocking {
        val claims = """{"access_token":{"fixture":null}}"""
        val challenges = mutableListOf<String?>()
        val waits = mutableListOf<Long>()
        val identity = object : AccountAuth by auth {
            override suspend fun silent(account: Account, forceRefresh: Boolean): Access {
                if (forceRefresh) challenges.add(account.pendingClaims)
                return Access(if (forceRefresh) "fresh" else "cached", 1)
            }
        }
        repo = CalendarRepository(db, identity, GraphClient(server.url("/")) { waits.add(it) }, clock)
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", 1).build())
        val header = java.util.Base64.getEncoder().encodeToString(claims.toByteArray())
        server.enqueue(MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Bearer claims=\"$header\"").build())
        enqueue(event("Created"))
        assertTrue(repo.writeEvent(calendar, null, { a, _ -> draft.write(zone, a) }) { true })
        val requests = List(3) { server.takeRequest() }
        assertEquals(listOf(1000L), waits)
        assertEquals(listOf(claims), challenges)
        assertEquals(listOf("Bearer cached", "Bearer cached", "Bearer fresh"), requests.map { it.headers["Authorization"] })
        assertEquals(1, requests.map { it.body!!.utf8() }.distinct().size)
        assertEquals("Created", cached().single().subject)
    }

    @Test fun offlineAndCancelledConfirmationMakeNoRequests() = runBlocking {
        online = false
        assertTrue(runCatching { repo.writeEvent(calendar, null, { a, _ -> draft.write(zone, a) }) { true } }.exceptionOrNull() is OfflineWrite)
        online = true
        assertFalse(repo.writeEvent(calendar, null, { a, _ -> draft.copy(teams = true).write(zone, a) }) { false })
        assertEquals(0, server.requestCount)
        assertTrue(cached().isEmpty())
    }

    @Test fun ambiguousCreateChecksTransactionBeforeAnotherPost() = runBlocking {
        val self = Attendee("", account.upn!!, "required", "")
        val applied = Json.parseToJsonElement(event("Exists")).jsonObject.toEvent("a", calendar.id)
            .copy(attendees = Json.encodeToString(listOf(self)), isOnlineMeeting = true)
        var posts = 0
        var checks = 0
        val service = object : CalendarService by graph {
            override suspend fun mutate(token: String, calendar: CalendarRow, write: EventWrite): Event? {
                posts++
                throw java.net.SocketTimeoutException()
            }
            override suspend fun findCreation(token: String, calendar: CalendarRow, transaction: String, window: ClosedRange<Instant>): Event {
                checks++
                assertEquals(draft.start.atZone(zone).minusDays(1).toInstant(), window.start)
                assertEquals(draft.end.atZone(zone).plusDays(1).toInstant(), window.endInclusive)
                assertTrue(transaction.isNotBlank())
                return applied
            }
        }
        repo = CalendarRepository(db, auth, service, clock)
        suspend fun save() = repo.writeEvent(calendar, null, { a, _ -> draft.write(zone, a) }) { true }
        assertTrue(runCatching { save() }.exceptionOrNull() is IOException)
        assertTrue(save())
        assertEquals(1, posts)
        assertEquals(1, checks)
        assertEquals(applied, cached().single())

        val another = draft.copy(teams = true, transactionId = java.util.UUID.randomUUID().toString())
        val changed = another.moveStart(draft.start.plusDays(8)).copy(subject = "Edited after timeout")
        assertTrue(runCatching {
            repo.writeEvent(calendar, null, { a, _ -> another.write(zone, a) }) { true }
        }.exceptionOrNull() is IOException)
        val other = calendar.copy(id = "other")
        db.dao().insertCalendars(listOf(other))
        assertTrue(runCatching {
            repo.writeEvent(other, null, { a, _ -> changed.write(zone, a) }) { true }
        }.exceptionOrNull() is PreviousCreateTarget)
        val recovered = runCatching {
            repo.writeEvent(calendar, null, { a, _ -> changed.write(zone, a) }) { true }
        }.exceptionOrNull() as RecoveredCreate
        assertEquals(applied, recovered.event)
        val next = changed.afterRecovery(recovered.event, account).write(zone, account, recovered.event)
        assertFalse(next.body!!.containsKey("attendees"))
        assertEquals(changed.subject, next.body.getValue("subject").jsonPrimitive.content)
        assertEquals(2, posts)
    }
}
