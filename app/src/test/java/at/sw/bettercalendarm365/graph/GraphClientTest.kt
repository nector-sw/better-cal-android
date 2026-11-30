package at.sw.bettercalendarm365.graph

import at.sw.bettercalendarm365.data.*
import java.time.LocalDate
import java.time.ZoneId
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.SocketTimeoutException
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

private fun json(body: String) = MockResponse.Builder().body(body).build()

class GraphClientTest {
    @Test fun creationRecoveryBoundsCalendarViewAndStopsAtPageCap() = runBlocking {
        val base = "https://graph.example/".toHttpUrl()
        val window = Instant.EPOCH..Instant.EPOCH.plusSeconds(180000)
        val calendar = CalendarRow("a", "c", "Lab", null, true, true, true)
        var requests = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            if (requests++ == 0) {
                assertEquals("/me/calendars/c/calendarView", url.encodedPath)
                assertEquals("id,transactionId", url.queryParameter("\$select"))
                assertEquals(window.start.toString(), url.queryParameter("startDateTime"))
                assertEquals(window.endInclusive.toString(), url.queryParameter("endDateTime"))
            }
            require(requests <= 4)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"value":[],"@odata.nextLink":"${base}page$requests"}""".toResponseBody()).build()
        }.build()
        val failure = runCatching { GraphClient(base, http).findCreation("fixture", calendar, "txn", window) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(4, requests)
    }

    @Test fun timeoutsNeverReplayMutations() = runBlocking {
        val c = CalendarRow("a", "c", "Team", null, true, true, true)
        val json = kotlinx.serialization.json.JsonObject(emptyMap())
        for (method in listOf("POST", "PATCH", "DELETE")) {
            var attempts = 0
            val http = OkHttpClient.Builder().addInterceptor {
                attempts++
                throw SocketTimeoutException("ambiguous")
            }.build()
            val graph = GraphClient(http = http) { fail("Unexpected write retry") }
            val write = EventWrite(method, "e".takeUnless { method == "POST" }, json.takeUnless { method == "DELETE" }, emptyList())
            assertTrue(runCatching { graph.mutate("fixture", c, write) }.exceptionOrNull() is SocketTimeoutException)
            assertEquals(1, attempts)
        }
    }

    @Test fun mapsAndFiltersBeforeReadingNextPageAndRetriesOnlyThatPage() = runBlocking {
        val base = "https://graph.example/".toHttpUrl()
        val paths = mutableListOf<String>()
        val mapped = mutableListOf<String>()
        val waits = mutableListOf<Long>()
        fun event(id: String) = """{"id":"$id","start":{"dateTime":"2026-05-12T09:00:00Z"},"end":{"dateTime":"2026-05-12T10:00:00Z"}}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals(30_000, chain.readTimeoutMillis())
            paths.add(chain.request().url.encodedPath)
            val body = when (paths.size) {
                1 -> """{"value":[${event("discard")}],"@odata.nextLink":"${base}next"}"""
                2 -> throw SocketTimeoutException()
                3 -> throw IOException()
                else -> """{"value":[${event("match")}]}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(body.toResponseBody()).build()
        }.build()
        val calendar = CalendarRow("a", "x/y", "Team", null, false, false, true, groupId = "a/b")
        val result = GraphClient(base, http) { waits.add(it) }.calendarView("fixture", calendar,
            DateWindow.full(LocalDate.now(), ZoneId.of("UTC"))) {
            if (it.eventId == "discard") assertEquals(1, paths.size)
            mapped.add(it.eventId)
            it.eventId == "match"
        }
        assertEquals(listOf("/me/calendarGroups/a%2Fb/calendars/x%2Fy/calendarView", "/next", "/next", "/next"), paths)
        assertEquals(listOf(1000L, 2000L), waits)
        assertEquals(listOf("discard", "match"), mapped)
        assertEquals(listOf("match"), result.map { it.eventId })
    }

    @Test fun cancellingPendingResponseCancelsOkHttpCall() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("delayed").bodyDelay(4, TimeUnit.SECONDS).build())
            val call = OkHttpClient().newCall(Request.Builder().url(server.url("/me")).build())
            val job = launch(start = CoroutineStart.UNDISPATCHED) { call.readGraphResponse() }
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            withTimeout(2000) { job.cancelAndJoin() }
            assertTrue(call.isCanceled())
        }
    }

    @Test fun profileAndTwoCalendarPages() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = GraphClient(server.url("/v1.0/"))
            server.enqueue(json("""{"id":"u","mail":null,"userPrincipalName":"user@lab.example","displayName":"Test","unused":42}"""))
            assertEquals(GraphUser("u", "user@lab.example", "Test"), client.me("fixture"))
            val next = server.url("/v1.0/me/calendars?cursor=a%2Bb")
            server.enqueue(json("""{"value":[{"id":"one","name":"Team","color":"blue","hexColor":"#0000ff",
                "owner":{"name":"Lab","address":"team@lab.example"},"canEdit":true,"isDefaultCalendar":false}],
                "@odata.nextLink":"$next"}"""))
            server.enqueue(json("""{"value":[{"id":"two","name":"Shared"}]}"""))
            server.enqueue(json("""{"id":"one"}"""))
            server.enqueue(json("""{"value":[]}"""))
            val listing = client.calendars("fixture")
            assertEquals("one", listing.defaultId)
            val calendars = listing.calendars
            assertEquals(listOf("one", "two"), calendars.map { it.id })
            assertEquals(GraphCalendar("one", "Team", "blue", "#0000ff", true,
                Owner("Lab", "team@lab.example")), calendars.first())
            val requests = List(5) { server.takeRequest() }
            assertTrue(requests.all { it.headers["Authorization"] == "Bearer fixture" })
            assertEquals(listOf("/v1.0/me", "/v1.0/me/calendars", "/v1.0/me/calendars", "/v1.0/me/calendar", "/v1.0/me/calendarGroups"), requests.map { it.url.encodedPath })
            assertEquals(next, requests[2].url)
            val fields = "id,name,color,hexColor,canEdit,owner"
            assertEquals(fields, requests[1].url.queryParameter("\$select"))
            assertEquals(fields, requests[3].url.queryParameter("\$select"))
            assertEquals("id,name", requests[4].url.queryParameter("\$select"))
            for (i in listOf(1, 4)) assertEquals("100", requests[i].url.queryParameter("\$top"))
        }
    }

    @Test fun respectsRetryAfterAndStopsAfterThreeRetries() = runBlocking {
        for (status in listOf(429, 503, 504)) {
            MockWebServer().use { server ->
                server.start()
                val waits = mutableListOf<Long>()
                val client = GraphClient(server.url("/")) { waits.add(it) }
                for (seconds in listOf(2, 0, 4, 0)) {
                    server.enqueue(MockResponse.Builder().code(status).addHeader("Retry-After", seconds).build())
                }
                val failure = runCatching { client.me("fixture") }.exceptionOrNull() as GraphFailure
                assertEquals(status, failure.status)
                assertEquals(listOf(2000L, 0L, 4000L), waits)
                assertEquals(4, server.requestCount)
            }
        }
    }

    @Test fun retryCanRecoverAndErrorsOtherThanThrottleAreFinal() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val waits = mutableListOf<Long>()
            val client = GraphClient(server.url("/")) { waits.add(it) }
            server.enqueue(MockResponse.Builder().code(503).build())
            server.enqueue(json("""{"value":[]}"""))
            server.enqueue(json("""{"id":"default"}"""))
            server.enqueue(json("""{"value":[]}"""))
            assertEquals("default", client.calendars("fixture").calendars.single().id)
            server.enqueue(MockResponse.Builder().code(403).build())
            assertEquals(403, (runCatching { client.me("fixture") }.exceptionOrNull() as GraphFailure).status)
            assertEquals(listOf(1000L), waits)
        }
    }

    @Test fun failedSecondPageRetainsPartialCalendarsAndMarksListingIncomplete() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val next = server.url("/page2")
            server.enqueue(json("""{"value":[{"id":"one","name":"Team"}],"@odata.nextLink":"$next"}"""))
            server.enqueue(MockResponse.Builder().code(403).build())
            server.enqueue(json("""{"id":"one"}"""))
            server.enqueue(json("""{"value":[]}"""))
            val listing = GraphClient(server.url("/")).calendars("fixture")
            assertEquals(listOf("one"), listing.calendars.map { it.id })
            assertEquals(ListingCount(1, error = "HTTP 403"), listing.report.primary)
        }
    }

    @Test fun refusesForeignNextLinkBeforeSendingBearer() = runBlocking {
        MockWebServer().use { server ->
            MockWebServer().use { other ->
                server.start()
                other.start()
                other.enqueue(json("""{"value":[]}"""))
                server.enqueue(json("""{"value":[],"@odata.nextLink":"${other.url("/page")}"}"""))
                server.enqueue(json("""{"id":"default"}"""))
                server.enqueue(json("""{"value":[]}"""))
                assertFalse(GraphClient(server.url("/")).calendars("fixture").report.primary.complete)
                assertEquals(0, other.requestCount)
                assertEquals(3, server.requestCount)
            }
        }
    }

    @Test fun addsFullDefaultCalendarOnlyWhenMissingFromAllPages() = runBlocking {
        for (listedInGroup in listOf(false, true)) MockWebServer().use { server ->
            server.start()
            server.enqueue(json("""{"value":[]}"""))
            server.enqueue(json("""{"id":"home","name":"Home","canEdit":true,"hexColor":"#abcdef","owner":{"address":"home@lab.example"}}"""))
            server.enqueue(json("""{"value":[{"id":"g"}]}"""))
            server.enqueue(json(if (listedInGroup) """{"value":[{"id":"home","name":"Listed"}]}""" else """{"value":[]}"""))
            val listing = GraphClient(server.url("/")).calendars("fixture")
            assertEquals("home", listing.defaultId)
            val expected = if (listedInGroup) GraphCalendar("home", "Listed", groupId = "g")
                else GraphCalendar("home", "Home", hexColor = "#abcdef", canEdit = true, owner = Owner(address = "home@lab.example"))
            assertEquals(listOf(expected), listing.calendars)
        }
    }

    @Test fun pagesGroupsAndTheirCalendarsAndMergesById() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val moreGroups = server.url("/groups-next")
            val moreCalendars = server.url("/calendars-next")
            server.enqueue(json("""{"value":[{"id":"one","name":"Default"}]}"""))
            server.enqueue(json("""{"id":"one"}"""))
            server.enqueue(json("""{"value":[{"id":"a/b"}],"@odata.nextLink":"$moreGroups"}"""))
            server.enqueue(json("""{"value":[{"id":"team"}]}"""))
            server.enqueue(json("""{"value":[{"id":"one","name":"Duplicate"}],"@odata.nextLink":"$moreCalendars"}"""))
            server.enqueue(json("""{"value":[{"id":"two","name":"Shared"}]}"""))
            server.enqueue(json("""{"value":[{"id":"three","name":"Team"}]}"""))
            val listing = GraphClient(server.url("/")).calendars("fixture")
            val calendars = listing.calendars
            assertEquals(listOf("Default", "Shared", "Team"), calendars.map { it.name })
            assertEquals(listOf(null, "a/b", "team"), calendars.map { it.groupId })
            assertEquals(DiscoveryReport(ListingCount(1), ListingCount(2),
                mapOf("a/b" to ListingCount(2), "team" to ListingCount(1))), listing.report)
            val requests = List(7) { server.takeRequest().url }
            for (i in listOf(4, 6)) {
                assertEquals("100", requests[i].queryParameter("\$top"))
                assertEquals("id,name,color,hexColor,canEdit,owner", requests[i].queryParameter("\$select"))
            }
            assertEquals(listOf("/me/calendars", "/me/calendar", "/me/calendarGroups", "/groups-next",
                "/me/calendarGroups/a%2Fb/calendars", "/calendars-next", "/me/calendarGroups/team/calendars"),
                requests.map { it.encodedPath })
        }
    }

    @Test fun rejectsRepeatedNextLinkBeforeRequestingItAgain() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val next = server.url("/page2")
            repeat(2) { server.enqueue(json("""{"value":[],"@odata.nextLink":"$next"}""")) }
            server.enqueue(json("""{"id":"default"}"""))
            server.enqueue(json("""{"value":[]}"""))
            assertFalse(GraphClient(server.url("/")).calendars("fixture").report.primary.complete)
            assertEquals(listOf("/me/calendars", "/page2", "/me/calendar", "/me/calendarGroups"),
                List(4) { server.takeRequest().url.encodedPath })
        }
    }

    @Test fun groupDiscoverySharesBackoffBudgetWithCalendarListing() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", 25).build())
            server.enqueue(json("""{"value":[]}"""))
            server.enqueue(json("""{"id":"default"}"""))
            server.enqueue(MockResponse.Builder().code(504).addHeader("Retry-After", 6).build())
            server.enqueue(json("""{"value":[]}"""))
            val waits = mutableListOf<Long>()
            val client = GraphClient(server.url("/")) { waits.add(it) }
            val listing = client.calendars("fixture")
            assertEquals("HTTP 504", listing.report.groups.error)
            assertEquals(listOf(25_000L), waits)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun calendarParsingIsIsolatedPerEntry() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val invalid = listOf("null", "42", "[]", "{}", """{"id":null}""", """{"id":" "}""", """{"id":42}""")
            val valid = listOf("""{"id":"a","color":"auto","owner":null,"unknown":1}""",
                """{"id":"b","name":null,"canEdit":null,"owner":{"address":"other@team.example"}}""")
            server.enqueue(json("""{"value":[${(invalid + valid).joinToString(",")}]}"""))
            server.enqueue(json("""{"id":"a"}"""))
            server.enqueue(json("""{"value":[]}"""))
            val listing = GraphClient(server.url("/")).calendars("fixture")
            assertEquals(listOf(GraphCalendar("a", "a", color = "auto"),
                GraphCalendar("b", "b", owner = Owner(address = "other@team.example"))), listing.calendars)
            assertEquals(ListingCount(2, skipped = invalid.size), listing.report.primary)
            assertEquals(invalid.size, listing.report.skipped)
        }
    }

    @Test fun excessiveRetryAfterFailsWithHttpStatusWithoutWaiting() = runBlocking {
        for ((status, headers, waits) in listOf(
            Triple(429, listOf("3600"), emptyList<Long>()),
            Triple(503, listOf("9999999999999999999999"), emptyList()),
            Triple(503, listOf("Fri, 01 Jan 2100 00:00:00 GMT"), emptyList()),
            Triple(504, listOf("20", "11"), listOf(20_000L)),
            Triple(429, listOf("20", "10", "1"), listOf(20_000L, 10_000L)),
        )) {
            MockWebServer().use { server ->
                server.start()
                headers.forEach {
                    server.enqueue(MockResponse.Builder().code(status).addHeader("Retry-After", it).build())
                }
                server.enqueue(MockResponse.Builder().code(403).build())
                val actualWaits = mutableListOf<Long>()
                val client = GraphClient(server.url("/")) { actualWaits.add(it) }
                val failure = runCatching { client.me("fixture") }.exceptionOrNull() as GraphFailure
                assertEquals(status, failure.status)
                assertEquals(waits, actualWaits)
                assertEquals(headers.size, server.requestCount)
            }
        }
    }

    @Test fun handlesHttpDateAndMalformedRetryAfter() {
        val now = Instant.parse("2024-01-01T00:00:00Z")
        assertEquals(3000L, retryDelay("Mon, 1 Jan 2024 00:00:03 GMT", 0, now))
        assertEquals(4000L, retryDelay("unknown", 2, now))
    }

    @Test fun eventPagesPreservePreferencesFloatingDatesAndMeetingLinks() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val next = server.url("/continuation")
            fun event(id: String, link: String) = """{"id":"$id","isAllDay":true,
                "start":{"dateTime":"2026-05-12T00:00:00.0000000","timeZone":"UTC"},
                "end":{"dateTime":"2026-05-13T00:00:00.0000000","timeZone":"UTC"},$link}"""
            val one = event("one", """"onlineMeeting":{"joinUrl":"https://meet.example/new"},"onlineMeetingUrl":"https://meet.example/old" """)
            val two = event("two", """"onlineMeetingUrl":"https://meet.example/old" """)
            server.enqueue(json("""{"value":[$one],"@odata.nextLink":"$next"}"""))
            server.enqueue(json("""{"value":[$two]}"""))
            val day = LocalDate.parse("2026-05-12")
            val range = DateWindow.near(day, ZoneId.of("Europe/Vienna"))
            val rows = GraphClient(server.url("/")).calendarView("test", CalendarRow("a","x/y","Lab",null,false,true,true), range)
            assertEquals(listOf("https://meet.example/new","https://meet.example/old"), rows.map { it.joinUrl })
            for (zone in listOf("Europe/Vienna","America/Los_Angeles").map(ZoneId::of)) {
                assertEquals(day, rows.first().start(zone).toLocalDate())
                assertEquals(day.plusDays(1), rows.first().end(zone).toLocalDate())
            }
            val first = server.takeRequest()
            assertEquals("/me/calendars/x%2Fy/calendarView", first.url.encodedPath)
            assertEquals("250", first.url.queryParameter("\$top"))
            assertEquals(range.start.toString(), first.url.queryParameter("startDateTime"))
            assertEquals(EVENT_FIELDS, first.url.queryParameter("\$select"))
            for (request in listOf(first, server.takeRequest())) {
                assertEquals("""outlook.timezone="UTC", outlook.body-content-type="text" """.trim(), request.headers["Prefer"])
            }
        }
    }
}
