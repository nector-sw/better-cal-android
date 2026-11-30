package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.material3.Surface
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onRoot
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.R
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.*
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE-w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val zone = ZoneId.of("Europe/Vienna")
    private val today = LocalDate.parse("2026-05-12")
    private val now = today.atTime(10, 15).atZone(zone)
    private val window = DateWindow.full(today, zone)

    private fun row(subject: String, offset: Long, hour: Int, minutes: Long, team: Boolean = true): Entry {
        val start = today.plusDays(offset).atTime(hour, 0).atZone(zone)
        return Entry(Event("lab", if (team) "team" else "studio", subject, start.toInstant().toEpochMilli(),
            start.plusMinutes(minutes).toInstant().toEpochMilli(), subject = subject, location = if (team) "Raum West" else "Atelier",
            organizerName = "Projektbüro", organizerAddress = "team@lab.example", responseStatus = "accepted",
            attendees = Json.encodeToString(listOf(Attendee("Planung", "plan@lab.example", "required", "accepted"))),
            bodyText = "Entwürfe gemeinsam durchgehen und die nächsten Schritte für den Prototyp festlegen.",
            webLink = "https://calendar.example/termin", joinUrl = "https://meet.example/termin"),
            if (team) "Projektteam" else "Werkstatt", if (team) "#388b79" else "#ce7935", "Labor")
    }

    private val workshop = row("Projektwerkstatt", 0, 9, 90)
    private val allDay = row("Projekttag", 0, 0, 1440).let { it.copy(event = it.event.copy(isAllDay = true,
        allDayStartDate = today.toString(), allDayEndDate = today.plusDays(1).toString())) }
    private val rows = listOf(allDay, workshop, row("Skizzen", 0, 10, 60, false), row("Entwurfsrunde", 0, 14, 75),
        row("Modellbau", 1, 8, 120, false), row("Planung", 2, 11, 60), row("Übergabe", 3, 9, 90),
        row("Briefing", -1, 9, 45), row("Abnahme", 9, 13, 60), row("Projektstart", -6, 11, 60))

    @Composable private fun Screen(screen: String) {
        when (screen) {
            "new-event", "teams-event" -> {
                val calendar = CalendarRow("lab", "c", "Projektteam", null, true, true, true)
                val draft = EventDraft(now.toLocalDateTime(), teams = true)
                EventEditor(if (screen == "new-event") draft else draft.copy(subject = "Projektwerkstatt",
                    people = workshop.event.people()), null, calendar, listOf(Account("lab", "Labor", "", "lab.example")),
                    listOf(calendar), {}, emptyList(), true, false, null, {}, { _, _, _ -> emptyList() }, {})
            }
            "series" -> { EventDetail(workshop, zone) {}; SeriesScope {} }
            "confirmation" -> {
                EventDetail(workshop, zone) {}
                ConfirmOutgoing(deleteWrite(workshop.event.copy(isOrganizer = true))) {}
            }
            "rsvp" -> EventDetail(workshop, zone, actions = { ResponseSection(workshop.event, true) { _, _, _ -> } }) {}
            "detail" -> EventDetail(workshop.copy(event = workshop.event.copy(
                categories = """["Planung","Entwurf"]""", reminder = 15, type = "occurrence", showAs = "busy",
                sensitivity = "private", attendees = "[]", webLink = null, joinUrl = null,
                recurrence = """{"pattern":{"type":"weekly","interval":2,"daysOfWeek":["tuesday"]}}""",
                bodyText = "Entwürfe gemeinsam durchgehen. Unterlagen auf https://team.example/plan\nMicrosoft Teams Need help? Join the meeting now"
            )), zone) {}
            "sync-settings" -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                SyncSettingsContent(30, CacheStats(247, 3, window.first.toString(), window.until.toString(), now.toInstant().toEpochMilli()),
                    false, false, {}, {}, zone)
            }
            "search", "empty" -> SearchResults(if (screen == "search") "Projekt" else "Exkursion", {}, false, {},
                if (screen == "search") listOf(workshop, rows.last()) else emptyList(), now, window, true,
                true, false, false, {}, {}, {}, extend = {})
            "settings" -> Column { SubScreenBar(R.string.settings) {}; SettingsScreen() }
            else -> {
                val calendars = listOf(CalendarRow("lab", "team", "Projektteam", "#388b79", true, true, true),
                    CalendarRow("lab", "studio", "Werkstatt", "#ce7935", true, false, true, hasExternalOwner = true),
                    personCalendar("lab", Contact("planung@lab.example", "Planung West")))
                val columns = calendars.mapIndexed { i, c ->
                    val id = i + 1L
                    ColumnSelection(CalendarColumn(id, listOf("Ich", "Team", "Planung West")[i], i), listOf(ColumnMember(id, c.accountKey, c.id)))
                }
                val ids = columns.take(2).map { it.column.id }.toSet()
                val view = when (screen) { "agenda" -> CalendarView.Agenda; "week" -> CalendarView.Week; else -> CalendarView.Month }
                val clock = if (view == CalendarView.Month) MonthFixture.now else now
                val date = when {
                    screen == "month-paged" -> MonthFixture.first.plusDays(1)
                    view == CalendarView.Month -> MonthFixture.first
                    else -> today
                }
                var heading by remember { mutableStateOf(YearMonth.from(date)) }
                CalendarFrame(view, date, clock, false, {}, {}, {}, {}, titleMonth = heading,
                    mode = if (screen == "month-dock") CalendarLayoutMode.Dock else CalendarLayoutMode.Top,
                    drawer = {
                        AppDrawer(view, "heute 10:10", true, false, {}, {}, listOf(Account("lab", "Labor", "", "lab.example",
                            upn = "team@lab.example"), Account("studio", "Atelier", "", "studio.example")),
                            calendars, { _, _ -> }, columns, ids, {}, {}, {}, listOf(R.string.people_section, R.string.free_busy,
                                R.string.reminders, R.string.accounts, R.string.diagnostics, R.string.settings).map { it to {} })
                    },
                    columnBar = { ColumnBar(columns, calendars, ids, {}, {}, {}, {}) },
                    dock = { ColumnDock(columns, calendars, ids, {}, {}, {}, {}) }) {
                    when (view) {
                        CalendarView.Agenda -> AgendaView(rows + row("Projektwoche", -1, 8, 3 * 1440),
                            window.copy(first = today), {}, now = now)
                        CalendarView.Week -> TimeGrid(rows + row("Projektwoche", 3, 10, 5 * 1440), today.minusDays(1), 7, now, {})
                        else -> MonthView(MonthFixture.rows, date, clock, continuous = screen != "month-paged",
                            onVisibleMonth = { heading = it }) {}
                    }
                }
            }
        }
    }

    private fun capture(screen: String, dark: Boolean) {
        compose.setContent { CalendarTheme(dark = dark, dynamic = false) { Surface(Modifier.fillMaxSize()) { Screen(screen) } } }
        if (screen == "drawer") compose.onNodeWithContentDescription("Menü").performClick()
        if (screen == "month") compose.onNode(hasScrollToIndexAction()).performTouchInput {
            swipe(center, center - Offset(0f, 29f), durationMillis = 600)
        }
        val mode = if (dark) "dark" else "light"
        (if (screen in listOf("confirmation", "series")) compose.onNode(isDialog()) else compose.onRoot()).captureRoboImage("$screen-de-$mode.png")
    }

    @Test fun dockDark() = capture("month-dock", true)
    @Test fun dockLight() = capture("month-dock", false)
    @Test fun drawerDark() = capture("drawer", true)
    @Test fun drawerLight() = capture("drawer", false)
    @Test fun settingsDark() = capture("settings", true)
    @Test fun settingsLight() = capture("settings", false)
    @Test fun responseDark() = capture("rsvp", true)
    @Test fun responseLight() = capture("rsvp", false)
    @Test fun confirmationDark() = capture("confirmation", true)
    @Test fun confirmationLight() = capture("confirmation", false)
    @Test fun seriesDialogDark() = capture("series", true)
    @Test fun seriesDialogLight() = capture("series", false)
    @Test fun teamsEventDark() = capture("teams-event", true)
    @Test fun teamsEventLight() = capture("teams-event", false)
    @Test fun newEventDark() = capture("new-event", true)
    @Test fun newEventLight() = capture("new-event", false)
    @Test fun syncSettingsDark() = capture("sync-settings", true)
    @Test fun syncSettingsLight() = capture("sync-settings", false)
    @Test fun agendaLight() = capture("agenda", false)
    @Test fun agendaDark() = capture("agenda", true)
    @Test fun weekLight() = capture("week", false)
    @Test fun weekDark() = capture("week", true)
    @Test fun monthLight() = capture("month", false)
    @Test fun monthDark() = capture("month", true)
    @Test fun monthPagedLight() = capture("month-paged", false)
    @Test fun monthPagedDark() = capture("month-paged", true)
    @Test fun detailLight() = capture("detail", false)
    @Test fun detailDark() = capture("detail", true)
    @Test fun searchLight() = capture("search", false)
    @Test fun searchDark() = capture("search", true)
    @Test fun emptyLight() = capture("empty", false)
    @Test fun emptyDark() = capture("empty", true)
}
