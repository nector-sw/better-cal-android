package at.sw.bettercalendarm365.ui

import at.sw.bettercalendarm365.data.Event
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class EventWhenTextTest {
    private val zone = ZoneId.of("Europe/Vienna")

    private fun timed(from: String, to: String) = Event(
        "a", "c", "e",
        LocalDateTime.parse(from).atZone(zone).toInstant().toEpochMilli(),
        LocalDateTime.parse(to).atZone(zone).toInstant().toEpochMilli(),
    )

    @Test fun timedEventsShowTheirRealEndDate() {
        val cases = listOf(
            timed("2026-05-12T09:00", "2026-05-12T10:30") to "May 12, 2026 · 09:00 – 10:30",
            // Ends at midnight right after its day: stays on that day.
            timed("2026-11-30T22:00", "2026-12-01T00:00") to "November 30, 2026 · 22:00 – 00:00",
            // Multi-day timed event ending at midnight keeps its real end date.
            timed("2026-05-12T09:00", "2026-05-14T00:00") to "May 12, 2026 · 09:00 – May 14, 2026 – 00:00",
            timed("2026-05-12T09:00", "2026-05-13T11:00") to "May 12, 2026 · 09:00 – May 13, 2026 – 11:00",
        )
        for ((event, expected) in cases) assertEquals(expected, eventWhenText(event, zone, Locale.US))
    }
}
