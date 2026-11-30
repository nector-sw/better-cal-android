package at.sw.bettercalendarm365.graph

import at.sw.bettercalendarm365.data.*
import java.time.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class PersonScheduleTest {
    private val day = LocalDate.parse("2026-05-12")
    private val window = DateWindow(day, day.plusDays(43), ZoneOffset.UTC)
    private val person = personCalendar("a", Contact("team+plan@lab.example"))

    @Test fun viennaMidnightsProduceFloatingLocalDatesAcrossSpringTransition() = runBlocking {
        val zone = ZoneId.of("Europe/Vienna")
        val first = LocalDate.parse("2026-03-28")
        val w = DateWindow(first, first.plusDays(3), zone)
        val blocks = listOf(
            BusyBlock(Instant.parse("2026-03-27T23:00:00Z"), Instant.parse("2026-03-28T23:00:00Z"), "oof"),
            BusyBlock(Instant.parse("2026-03-28T23:00:00Z"), Instant.parse("2026-03-29T22:00:00Z"), "oof"),
            BusyBlock(Instant.parse("2026-03-29T00:00:00Z"), Instant.parse("2026-03-30T00:00:00Z"), "busy"))
        val rows = scheduleEvents(person, w, { it }) { _, _ -> blocks }
        assertEquals(listOf(true, true, false), rows.map { it.isAllDay })
        assertEquals(listOf("2026-03-28", "2026-03-29", null), rows.map { it.allDayStartDate })
        assertEquals(listOf("2026-03-29", "2026-03-30", null), rows.map { it.allDayEndDate })
    }

    @Test fun deniedCalendarWithoutScheduleIsUnavailableAndSearchSkipsFallback() = runBlocking {
        var payload = """{"value":[]}"""
        val methods = mutableListOf<String>()
        val client = GraphClient(http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            methods += request.method
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (request.method == "GET") 403 else 200).message("fixture")
                .body(payload.toResponseBody()).build()
        }.build())
        assertTrue(runCatching { client.calendarView("fixture", person, window) }.exceptionOrNull() is FreeBusyUnavailable)
        assertTrue(client.calendarView("fixture", person, window, allowSchedule = false).isEmpty())
        assertEquals(listOf("GET", "POST", "GET"), methods)
        payload = """{"value":[{"scheduleId":"${person.personAddress}","scheduleItems":[]}]}"""
        assertTrue(runCatching { client.calendarView("fixture", person, window) }.exceptionOrNull() is FreeBusyUnavailable)
        for (code in listOf("ErrorAccessDenied", "ErrorNoFreeBusyAccess", "5037")) {
            payload = """{"value":[{"scheduleId":"${person.personAddress}","error":{"responseCode":"$code"}}]}"""
            assertTrue(code, runCatching { client.calendarView("fixture", person, window) }.exceptionOrNull() is FreeBusyUnavailable)
        }
    }

    @Test fun directPersonUsesCalendarViewWithLiteralAtAndEncodedPlus() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor {
            val request = it.request()
            assertEquals("/v1.0/users/team%2Bplan@lab.example/calendar/calendarView", request.url.encodedPath)
            assertEquals(window.start.toString(), request.url.queryParameter("startDateTime"))
            assertEquals("250", request.url.queryParameter("\$top"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"value":[]}""".toResponseBody()).build()
        }.build()
        assertTrue(GraphClient("https://graph.example/v1.0/".toHttpUrl(), http).calendarView("test", person, window).isEmpty())
    }

    @Test fun deniedPersonReadsChunkedSchedulesAndKeepsOnlyAvailability() = runBlocking {
        for (denied in listOf(403, 404, 400)) {
            val chunks = mutableListOf<JsonObject>()
            val http = OkHttpClient.Builder().addInterceptor {
                val request = it.request()
                val (code, data) = if (request.method == "GET") denied to """{"error":{"code":"ErrorAccessDenied"}}"""
                else {
                    assertEquals("/v1.0/me/calendar/getSchedule", request.url.encodedPath)
                    chunks += Json.parseToJsonElement(Buffer().apply { request.body!!.writeTo(this) }.readUtf8()).jsonObject
                    fun item(status: String) = """{"status":"$status","subject":"secret","start":{"dateTime":"2026-05-12T00:00:00"},
                        "end":{"dateTime":"2026-05-13T00:00:00"}}"""
                    200 to """{"value":[{"scheduleId":"${person.personAddress}","scheduleItems":[${item("free")},${item("tentative")}]}]}"""
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                    .body(data.toResponseBody()).build()
            }.build()
            val client = GraphClient("https://graph.example/v1.0/".toHttpUrl(), http, statusLabel = { "Mit Vorbehalt" })
            val block = client.calendarView("fixture", person, window).single()
            assertEquals(2, chunks.size)
            assertEquals(chunks.first()["endTime"], chunks.last()["startTime"])
            assertEquals("2026-06-23T00:00:00", chunks.last().getValue("startTime").jsonObject.getValue("dateTime").jsonPrimitive.content)
            for (chunk in chunks) {
                assertEquals(30, chunk.getValue("availabilityViewInterval").jsonPrimitive.int)
                assertEquals(person.personAddress, chunk.getValue("schedules").jsonArray.single().jsonPrimitive.content)
            }
            assertTrue(block.isFreeBusy && block.isAllDay)
            assertEquals("tentative", block.showAs)
            assertEquals("Mit Vorbehalt", block.subject)
            assertEquals(day.toString(), block.allDayStartDate)
            assertTrue(block.searchText.isEmpty() && block.bodyText.isEmpty())
        }
    }

    @Test fun compactAvailabilityPreservesStatusRunsAndRejectsIncompleteWindows() {
        val from = Instant.EPOCH
        fun blocks(view: String, requireAvailability: Boolean = false) =
            parseSchedules("""{"value":[{"scheduleId":"team@lab.example","availabilityView":"$view"}]}""",
                listOf("team@lab.example"), from, from.plusSeconds(6 * 1800L), requireAvailability).single().blocks
        val actual = blocks("012234")!!
        assertEquals(listOf("tentative", "busy", "oof", "workingElsewhere"), actual.map { it.status })
        assertEquals(BusyBlock(from.plusSeconds(3600), from.plusSeconds(7200), "busy"), actual[1])
        assertTrue(blocks("000000")!!.isEmpty())
        for (invalid in listOf("0", "000?00")) {
            assertNull(blocks(invalid))
            val failure = assertThrows(java.io.IOException::class.java) { blocks(invalid, requireAvailability = true) }
            assertFalse(failure is FreeBusyUnavailable)
        }
    }

    @Test fun missingAndDeniedRecipientsAreUnknown() {
        val addresses = listOf("one@lab.example", "two@lab.example", "three@lab.example")
        val raw = """{"value":[{"scheduleId":"TWO@lab.example","scheduleItems":[]},
            {"scheduleId":"one@lab.example","error":{"responseCode":"denied"}}]}"""
        assertEquals(listOf(null, emptyList<BusyBlock>(), null), parseSchedules(raw, addresses, window.start, window.end).map { it.blocks })
    }
}
