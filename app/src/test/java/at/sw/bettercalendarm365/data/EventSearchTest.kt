package at.sw.bettercalendarm365.data

import androidx.room.Room
import java.time.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import at.sw.bettercalendarm365.graph.toEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EventSearchTest {
    private val event = Json.parseToJsonElement("""{
        "id":"fixture","subject":"Straße 30%","location":{"displayName":"Büro_A"},
        "start":{"dateTime":"2026-05-12T09:00:00"},"end":{"dateTime":"2026-05-12T11:00:00"},
        "organizer":{"emailAddress":{"name":"Café","address":"team@lab.example"}},
        "attendees":[{"emailAddress":{"name":"Gäste","address":"guest@work.example"}}],
        "categories":["Résumé"],"body":{"content":"Abläufe \\ intern"}
    }""").jsonObject.toEvent("a","one")

    @Test fun sqlAndPureMatcherAgreeOnEveryFieldAndLiteralWildcards() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CalendarDatabase::class.java).build()
        try {
            val now = Instant.parse("2026-05-12T10:00:00Z")
            val window = DateWindow.full(now.atZone(ZoneOffset.UTC).toLocalDate(), ZoneOffset.UTC)
            db.dao().insert(Account("a", "Lab", "", "lab.example"))
            db.dao().insertCalendars(listOf("one", "two").map { CalendarRow("a", it, it, null, false, false, it == "one") })
            val hour = 3600_000L
            fun shifted(id: String, hours: Int) = event.copy(eventId = id, startUtcMillis = event.startUtcMillis + hours * hour,
                endUtcMillis = event.endUtcMillis + hours * hour)
            db.events().put(listOf(event, shifted("soon", 4), shifted("past", -24), shifted("older", -48), event.copy(calendarId = "two")))
            for ((query, body, expected) in listOf(
                Triple("STRASSE buro cafe GASTE résumé", false, true), Triple("team@lab guest@work", false, true),
                Triple("strasse buro cafe gaste resume team lab guest work 30% absent", false, true),
                Triple("cafe".padEnd(200) + "absent ".repeat(5000), false, true),
                Triple("30% _a", false, true), Triple("90%", false, false), Triple("oXa", false, false),
                Triple("%%", false, false), Triple("__", false, false), Triple("ablaufe", false, false),
                Triple("ablaufe \\", true, true), Triple("a", true, false), Triple("ab absent", true, false)
            )) {
                assertEquals(query, expected, EventSearch.matches(event, EventSearch.tokens(query), body))
                val ids = db.events().search(query, body, window, now).first().map { it.event.eventId }
                assertEquals(query, if (expected) listOf("fixture","soon","past","older") else emptyList(), ids)
            }
        } finally { db.close() }
    }
}
