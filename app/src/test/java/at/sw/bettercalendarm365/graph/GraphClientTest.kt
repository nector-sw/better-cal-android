package at.sw.bettercalendarm365.graph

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
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

private fun json(body: String) = MockResponse.Builder().body(body).build()

class GraphClientTest {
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
                "owner":{"name":"Lab","address":"team@lab.example"},"canEdit":true,"isDefaultCalendar":true}],
                "@odata.nextLink":"$next"}"""))
            server.enqueue(json("""{"value":[{"id":"two","name":"Shared"}]}"""))
            server.enqueue(json("""{"value":[]}"""))
            val calendars = client.calendars("fixture")
            assertEquals(listOf("one", "two"), calendars.map { it.id })
            assertEquals(GraphCalendar("one", "Team", "blue", "#0000ff", true, true,
                Owner("Lab", "team@lab.example")), calendars.first())
            val requests = List(4) { server.takeRequest() }
            assertTrue(requests.all { it.headers["Authorization"] == "Bearer fixture" })
            assertEquals(listOf("/v1.0/me", "/v1.0/me/calendars", "/v1.0/me/calendars", "/v1.0/me/calendarGroups"), requests.map { it.url.encodedPath })
            assertEquals(next, requests[2].url)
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
            server.enqueue(json("""{"value":[]}"""))
            assertTrue(client.calendars("fixture").isEmpty())
            server.enqueue(MockResponse.Builder().code(403).build())
            assertEquals(403, (runCatching { client.me("fixture") }.exceptionOrNull() as GraphFailure).status)
            assertEquals(listOf(1000L), waits)
        }
    }

    @Test fun failedSecondPageDoesNotReturnPartialCalendars() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val next = server.url("/page2")
            server.enqueue(json("""{"value":[{"id":"one","name":"Team"}],"@odata.nextLink":"$next"}"""))
            server.enqueue(MockResponse.Builder().code(403).build())
            val failure = runCatching { GraphClient(server.url("/")).calendars("fixture") }.exceptionOrNull()
            assertEquals(403, (failure as GraphFailure).status)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun refusesForeignNextLinkBeforeSendingBearer() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(json("""{"value":[],"@odata.nextLink":"https://other.example/page"}"""))
            assertTrue(runCatching { GraphClient(server.url("/")).calendars("fixture") }.exceptionOrNull() is IOException)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun pagesGroupsAndTheirCalendarsAndMergesById() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val moreGroups = server.url("/groups-next")
            val moreCalendars = server.url("/calendars-next")
            server.enqueue(json("""{"value":[{"id":"one","name":"Default"}]}"""))
            server.enqueue(json("""{"value":[{"id":"a/b"}],"@odata.nextLink":"$moreGroups"}"""))
            server.enqueue(json("""{"value":[{"id":"team"}]}"""))
            server.enqueue(json("""{"value":[{"id":"one","name":"Duplicate"}],"@odata.nextLink":"$moreCalendars"}"""))
            server.enqueue(json("""{"value":[{"id":"two","name":"Shared"}]}"""))
            server.enqueue(json("""{"value":[{"id":"three","name":"Team"}]}"""))
            val calendars = GraphClient(server.url("/")).calendars("fixture")
            assertEquals(listOf("Default", "Shared", "Team"), calendars.map { it.name })
            assertEquals(listOf("/me/calendars", "/me/calendarGroups", "/groups-next",
                "/me/calendarGroups/a%2Fb/calendars", "/calendars-next", "/me/calendarGroups/team/calendars"),
                List(6) { server.takeRequest().url.encodedPath })
        }
    }

    @Test fun rejectsRepeatedNextLinkBeforeRequestingItAgain() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val next = server.url("/page2")
            repeat(2) { server.enqueue(json("""{"value":[],"@odata.nextLink":"$next"}""")) }
            server.enqueue(MockResponse.Builder().code(403).build())
            val failure = runCatching { GraphClient(server.url("/")).calendars("fixture") }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun groupDiscoverySharesBackoffBudgetWithCalendarListing() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", 25).build())
            server.enqueue(json("""{"value":[]}"""))
            server.enqueue(MockResponse.Builder().code(504).addHeader("Retry-After", 6).build())
            server.enqueue(json("""{"value":[]}"""))
            val waits = mutableListOf<Long>()
            val client = GraphClient(server.url("/")) { waits.add(it) }
            val failure = runCatching { client.calendars("fixture") }.exceptionOrNull() as GraphFailure
            assertEquals(504, failure.status)
            assertEquals(listOf(25_000L), waits)
            assertEquals(3, server.requestCount)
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
}
