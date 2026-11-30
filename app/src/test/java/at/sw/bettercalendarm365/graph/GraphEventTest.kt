package at.sw.bettercalendarm365.graph

import java.time.*
import java.util.Base64
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GraphEventTest {
    @Test fun editorReadsEntireDescriptionWhileRoomKeepsSearchPreview() {
        val body = "x".repeat(21_000)
        val json = Json.parseToJsonElement("""{"id":"e","start":{"dateTime":"2026-05-12T10:00:00Z"},
            "end":{"dateTime":"2026-05-12T11:00:00Z"},"body":{"contentType":"text","content":"$body"}}""").jsonObject
        val full = json.toEvent("a", "c", fullBody = true)
        assertEquals(body, full.bodyText)
        assertEquals(json.toEvent("a", "c"), full.forCache())
    }

    @Test fun safeLinkInHtmlProtectsMeetingBlockEvenWhenVisibleTextHasNoUrl() {
        val graph = """{"id":"e","start":{"dateTime":"2026-05-12T10:00:00Z"},"end":{"dateTime":"2026-05-12T11:00:00Z"},
            "body":{"contentType":"html","content":"<a href='https%253A%252F%252Fteams.microsoft.com%252Fmeet%252Fexample'>Join</a>"}}"""
        val event = Json.parseToJsonElement(graph).jsonObject.toEvent("a", "c")
        assertEquals("Join", event.bodyText)
        assertTrue(event.hasMeetingLink)
    }

    @Test fun midnightRepresentationsGiveTheSameFloatingDateAcrossDstAndDeviceZones() {
        for ((start, end) in listOf(
            "2026-03-29T00:00:00.0000000" to "2026-03-30T00:00:00.0000000",
            "2026-03-28T23:00:00Z" to "2026-03-29T22:00:00Z",
            "2026-03-29T00:00:00+01:00" to "2026-03-30T00:00:00+02:00",
        )) {
            val event = Json.parseToJsonElement("""{"id":"day","iCalUId":"meeting","isAllDay":true,
                "isReminderOn":true,"reminderMinutesBeforeStart":1080,"originalStartTimeZone":"W. Europe Standard Time","start":{"dateTime":"$start","timeZone":"UTC"},
                "end":{"dateTime":"$end","timeZone":"UTC"},"onlineMeeting":{"joinUrl":"https://meet.example/session"},
                "onlineMeetingUrl":"https://meet.example/legacy"}""").jsonObject.toEvent("a","c")
            assertEquals("meeting", event.iCalUId)
            assertEquals(1080, event.reminder)
            assertTrue(EVENT_FIELDS.split(',').containsAll(listOf("iCalUId", "isReminderOn", "reminderMinutesBeforeStart")))
            assertEquals("https://meet.example/session", event.joinUrl)
            for (zone in listOf("Europe/Vienna", "America/Los_Angeles").map(ZoneId::of)) {
                assertEquals(LocalDate.parse("2026-03-29"), event.start(zone).toLocalDate())
                assertEquals(LocalDate.parse("2026-03-30"), event.end(zone).toLocalDate())
            }
        }
    }

    @Test fun onlyDecodableJsonClaimsAreForwarded() {
        val claims = """{"access_token":{"fixture":{"essential":true}}}"""
        val encoded = Base64.getEncoder().encodeToString(claims.toByteArray())
        assertEquals(claims, decodeClaims(listOf("Basic realm=\"calendar\"", "Bearer error=\"insufficient_claims\", CLAIMS = \"$encoded\"")))
        for (bad in listOf("not-base64!", "bm90IGpzb24=", "W10=")) {
            assertNull(decodeClaims(listOf("Bearer claims=\"$bad\"")))
        }
    }

    @Test fun plainAndHtmlSearchTextUseOnlyTheStoredBody() {
        val prefix = "é".repeat(20_000)
        for ((type, body) in listOf("text" to prefix + "tail", "html" to "<p>${prefix}tail</p>")) {
            val e = Json.parseToJsonElement("""{"id":"body","start":{"dateTime":"2026-01-01T09:00:00Z"},
                "end":{"dateTime":"2026-01-01T10:00:00Z"},"body":{"contentType":"$type","content":"$body"}}""")
                .jsonObject.toEvent("a", "c")
            assertEquals(prefix, e.bodyText)
            assertEquals("e".repeat(20_000), e.bodySearchText)
        }
    }

    @Test fun htmlFallbackIsStoredAndSearchedAsPlainText() {
        val event = Json.parseToJsonElement("""{"id":"body","start":{"dateTime":"2026-05-10T09:00:00Z"},
            "end":{"dateTime":"2026-05-10T10:00:00Z"},
            "body":{"contentType":"HTML","content":"<p>Café &amp; <b>Planung</b></p>"}}""").jsonObject.toEvent("a","c")
        assertEquals("Café & Planung", event.bodyText)
        assertEquals("cafe & planung", event.bodySearchText)
    }
}
