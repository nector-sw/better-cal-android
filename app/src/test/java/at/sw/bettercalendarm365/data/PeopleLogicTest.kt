package at.sw.bettercalendarm365.data

import at.sw.bettercalendarm365.ui.dayColumnWidth
import kotlinx.serialization.json.Json
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class PeopleLogicTest {
    @Test fun contactsCountDistinctEventsPerNormalizedAddress() {
        val address = "desk@lab.example"
        val people = Json.encodeToString(listOf(Attendee("Büro", address.uppercase(), "", "")))
        val rows = listOf(EventContacts("", address, people), EventContacts("", "other@lab.example", people))
        assertEquals(listOf(Contact(address, "Büro"), Contact("other@lab.example")), rankedContacts(rows))
        for (bad in listOf("desk", "a..b@lab.example", "a@-lab.example", "a@lab example")) assertFalse(validAddress(bad))
    }

    @Test fun columnWidthsKeepOneAxisAndScrollOnlyWhenNecessary() {
        for ((width, count, expected) in listOf(Triple(413f, 3, 120f), Triple(300f, 3, 120f),
            Triple(653f, 4, 150f), Triple(393f, 1, 340f))) {
            assertEquals(expected, dayColumnWidth(width, count), 0f)
        }
    }

    @Test fun commonSlotsUseTheUnionOfBusyIntervalsAndRequireKnownAvailability() {
        fun at(minute: Int) = Instant.EPOCH.plusSeconds(minute * 60L)
        fun schedule(vararg ranges: Pair<Int, Int>) = PersonSchedule("", ranges.map { BusyBlock(at(it.first), at(it.second), "busy") })
        val cases = listOf(
            listOf(schedule()) to 0,
            listOf(schedule(30 to 60)) to 0,
            listOf(schedule(-10 to 5, 20 to 30), schedule(5 to 20)) to 30,
            listOf(schedule(0 to 31)) to null,
            listOf(schedule(0 to 5), schedule(3 to 15, 66 to 80)) to 15,
            listOf(schedule(), PersonSchedule("", null)) to null,
        )
        for ((schedules, expected) in cases) assertEquals(expected?.let(::at), commonFreeSlot(schedules, at(0), at(60), 30))
    }
}
