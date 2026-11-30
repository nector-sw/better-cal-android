package at.sw.bettercalendarm365.ui

import androidx.compose.ui.graphics.Color
import at.sw.bettercalendarm365.data.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

internal object MonthFixture {
    val first = LocalDate.of(2026, 11, 30)
    val now = first.atTime(10, 15).atZone(ZoneId.of("Europe/Vienna"))
    fun event(name: String, date: Int, hour: Int, hours: Long, color: String = "#305992"): Entry {
        val start = now.plusDays(date.toLong()).withHour(hour).withMinute(0)
        return Entry(Event("lab", color, name, start.toInstant().toEpochMilli(), start.plusHours(hours).toInstant().toEpochMilli(),
            subject = name, responseStatus = "accepted"), "Team", color, "Labor")
    }
    private fun Entry.edit(change: Event.() -> Event) = copy(event = event.change())
    val bar = event("Projektwoche", -3, 0, 144).edit { copy(isAllDay = true) }
    val rows = listOf(bar, event("Planung", 0, 8, 52, "#7c417e").edit { copy(type = "occurrence") },
        event("Entwurf", -4, 9, 1).edit { copy(isOnlineMeeting = true) },
        event("Serie", -2, 9, 1).edit { copy(type = "exception") },
        event("Labor", 0, 9, 1, "#ad591c").edit { copy(responseStatus = "tentative") },
        event("Budget", 0, 11, 1).edit { copy(responseStatus = "declined") }, event("Demo", 0, 13, 1),
        event("Review", 0, 14, 1), event("Briefing", 2, 8, 1).edit { copy(hasMeetingLink = true) },
        event("Abnahme", 3, 11, 1).edit { copy(type = "occurrence") }, event("Modell", 6, 9, 1),
        event("Skizzen", 9, 10, 1), event("Aufbau", 13, 8, 32, "#406d55"))
}

class MonthGridTest {
    @Test fun laneBudgetAndOverflowByDay() {
        val day = MonthFixture.first
        val zone = MonthFixture.now.zone
        val chips = List(5) { MonthFixture.event("Chip $it", 0, 9 + it, 1) }
        val bars = List(5) { MonthFixture.event("Bar $it", 0, 23, 2) }
        for (n in 0..5) {
            val week = MonthEntries(chips.reversed() + bars.take(n), zone).week(day)
            val shown = minOf(n, 4)
            assertEquals(shown, week.lanes)
            assertEquals(bars.take(shown), week.bars.map { it.entry })
            assertEquals(chips.take(4 - shown), week.cells[0].chips)
            assertEquals(1 + n, week.cells[0].hidden)
            assertEquals(n - shown, week.cells[1].hidden)
            assertEquals(0, week.cells[2].hidden)
            assertTrue(week.cells.drop(1).all { it.chips.isEmpty() })
        }
        val week = MonthEntries(MonthFixture.rows, zone).week(day)
        assertTrue(week.bars.first { it.entry == MonthFixture.bar }.before)
        assertEquals(2, week.cells[0].hidden)
    }

    @Test fun markersFollowResponseSeriesAndAllMeetingSources() {
        val e = MonthFixture.bar.event.copy(isOrganizer = false)
        val plain = ChipMarkers("", false, false, false, false)
        for ((event, expected) in listOf(
            e to plain, e.copy(responseStatus = "notResponded") to plain.copy(response = "?"),
            e.copy(responseStatus = "none") to plain.copy(response = "?"),
            e.copy(responseStatus = "none", isOrganizer = true) to plain,
            e.copy(responseStatus = "tentative") to plain.copy(response = "~"),
            e.copy(responseStatus = "tentativelyAccepted") to plain.copy(response = "~"),
            e.copy(responseStatus = "declined") to plain.copy(strike = true, faded = true),
            e.copy(isCancelled = true) to plain.copy(strike = true),
            e.copy(type = "exception") to plain.copy(recurring = true),
            e.copy(type = "occurrence") to plain.copy(recurring = true),
            e.copy(seriesMasterId = "s") to plain.copy(recurring = true),
            e.copy(joinUrl = "https://meet.example/session") to plain.copy(online = true),
            e.copy(hasMeetingLink = true) to plain.copy(online = true),
            e.copy(isOnlineMeeting = true) to plain.copy(online = true)
        )) assertEquals(event.toString(), expected, chipMarkers(event))
    }

    @Test fun calendarPaletteReservesAssignedColorsAndSeparatesAccounts() {
        fun row(account: String, id: String, color: String?) = CalendarRow(account, id, id, color, false, false, false)
        val first = listOf(row("a", "1", null), row("a", "2", "#4f6bed"), row("a", "3", "#4f6bed"))
        val all = first + listOf(row("b", "1", "auto"), row("b", "2", "#4F6BED"), row("b", "3", "invalid"))
        val colors = assignCalendarColors(all)
        val expected = listOf(0xffe07b1f, 0xff4f6bed, 0xff4f6bed, 0xff8c55d6, 0xff2e9d4f, 0xffd0498f)
        for ((i, row) in all.withIndex()) assertEquals(Color(expected[i]), colors[row.accountKey to row.id])
        assertEquals(assignCalendarColors(first), colors.filterKeys { it.first == "a" })
        assertEquals(colors, assignCalendarColors(all))
        val named = assignCalendarColors(listOf(row("a", "1", "lightOrange"), row("a", "2", "#4f6bed"), row("a", "3", "auto")))
        assertEquals(Color(0xffe07b1f), named["a" to "1"])
        assertEquals(Color(0xff8c55d6), named["a" to "3"])
    }

    @Test fun barTextContrastsWithLightAndDarkCalendarColors() {
        for ((color, ink) in listOf(Color.Yellow to Color.Black, Color.Blue to Color.White,
            Color.White to Color.Black, Color.Black to Color.White)) assertEquals(ink, barTextColor(color))
    }

    @Test fun onlyMissingBandsAreRequested() {
        val base = MonthFixture.first
        fun range(from: Int, until: Int) = DateWindow(base.plusWeeks(from.toLong()), base.plusWeeks(until.toLong()), ZoneOffset.UTC)
        val w = range(0, 16)
        val regular = SyncState("a", "c", range(2, 6).first.toString(), range(2, 6).until.toString())
        for ((prior, expected) in listOf(null to listOf(range(0, 2), range(6, 16)),
            range(-3, 7) to listOf(range(7, 16)), range(9, 20) to listOf(range(0, 2), range(6, 9)),
            w to emptyList())) assertEquals(expected, missingMonthRanges(w, regular, prior))
    }
}
