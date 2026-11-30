package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import at.sw.bettercalendarm365.R
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import at.sw.bettercalendarm365.data.*
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE-w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeopleScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val day = LocalDate.of(2026, 5, 12)
    private val now = day.atTime(8, 30).atZone(ZoneId.of("Europe/Vienna"))
    private val calendars = listOf(CalendarRow("a", "c", "Projektteam", "#388b79", true, true, true),
        personCalendar("a", Contact("studio@lab.example", "Atelier")), personCalendar("b", Contact("plan@lab.example", "Planung")))
    private val columns = calendars.mapIndexed { i, c -> ColumnSelection(CalendarColumn(i + 1L, c.name, i),
        listOf(ColumnMember(i + 1L, c.accountKey, c.id))) }
    private val rows = calendars.mapIndexed { i, c ->
        Entry(Event(c.accountKey, c.id, "e$i", at(9 + i).toEpochMilli(), at(11 + i).toEpochMilli(),
            subject = listOf("Entwurfsrunde", "Modellbau", "Belegt")[i], showAs = "busy", isFreeBusy = i == 2), c.name, c.color, "Labor")
    } + Entry(Event("a", "c", "all", at(0).toEpochMilli(), at(0).plusSeconds(86400).toEpochMilli(), subject = "Projekttag",
        isAllDay = true, allDayStartDate = day.toString(), allDayEndDate = day.plusDays(1).toString()), "Projektteam", "#388b79", "Labor")

    private fun at(hour: Int) = day.atTime(hour, 0).atZone(now.zone).toInstant()

    @Composable private fun Screen(screen: String) {
        when (screen) {
            "calendar-sheet" -> {
                Screen("column-week")
                val accounts = listOf(Account("a", "Labor", "", "lab.example"), Account("b", "Planung", "", "plan.example"))
                val rows = calendars.map { row -> PickerRow(row, accounts.first { it.key == row.accountKey },
                    if (row.isPerson) "Person · ${row.personAddress}" else "team@lab.example") }
                CalendarPickerSheet(columns.first(), rows, emptySet(), {}, { _, _ -> }, true, {}, {}, {})
            }
            "columns" -> ColumnsScreen(columns, calendars, emptyList(), { _, _, _, _ -> }, { _, _ -> }, {})
            "reminders" -> Page("Erinnerungen") { ReminderSettings() }
            "diagnostics" -> Diagnostics(emptyList())
            "people" -> PeopleCalendars("Labor", calendars.filter { it.isPerson }.take(1), {}, { _, _ -> }, {}, {})
            "free-busy" -> {
                val schedules = calendars.mapIndexed { i, c -> PersonSchedule(if (i == 0) "" else c.personAddress,
                    listOf(BusyBlock(at(8 + i), at(10 + i), "busy"), BusyBlock(at(14 + i), at(15 + i), "busy"))) }
                FreeBusyContent(day, now, schedules.drop(1).map { it.address }, schedules, false, {}, {}, {}, {})
            }
            else -> {
                val view = if (screen == "column-day") CalendarView.Day else CalendarView.Week
                CalendarFrame(view, day, now, false, {}, {}, {}, {}, columnBar = {
                    ColumnBar(columns, calendars, columns.map { it.column.id }.toSet(), {}, {}, {}, {})
                }) {
                    if (view == CalendarView.Day) ColumnDayGrid(columns, rows, day, now) {}
                    else {
                        TimeGrid(rows.filter { it.event.calendarId == "c" }, day.minusDays(1), 7, now, {})
                    }
                }
            }
        }
    }

    private fun capture(screen: String, dark: Boolean) {
        compose.setContent { CalendarTheme(dark = dark, dynamic = false) { Surface(Modifier.fillMaxSize()) {
            if (screen in listOf("people", "free-busy", "columns", "reminders", "diagnostics")) Column {
                val title = when (screen) {
                    "people" -> R.string.people_section
                    "free-busy" -> R.string.free_busy
                    "columns" -> R.string.columns
                    "reminders" -> R.string.reminders
                    else -> R.string.diagnostics
                }
                SubScreenBar(title) {}
                CompositionLocalProvider(LocalPageInAppBar provides true) { Screen(screen) }
            } else Screen(screen)
        } } }
        if (screen == "calendar-sheet") {
            val search = compose.onNode(hasSetTextAction())
            search.assertIsFocused().performTextInput("ate")
            search.assertTextContains("ate")
            compose.onNode(hasText("Atelier") and isToggleable()).assertIsDisplayed()
            compose.onNode(hasText("Planung") and isToggleable()).assertDoesNotExist()
            compose.mainClock.advanceTimeBy(300)
            compose.waitForIdle()
        }
        (if (screen == "calendar-sheet") compose.onNode(isDialog()) else compose.onRoot()).captureRoboImage("$screen-de-${if (dark) "dark" else "light"}.png")
    }
    @Test fun columnsLight() = capture("columns", false)
    @Test fun columnsDark() = capture("columns", true)
    @Test fun remindersLight() = capture("reminders", false)
    @Test fun remindersDark() = capture("reminders", true)
    @Test fun diagnosticsLight() = capture("diagnostics", false)
    @Test fun diagnosticsDark() = capture("diagnostics", true)
    @Test fun sheetLight() = capture("calendar-sheet", false)
    @Test fun sheetDark() = capture("calendar-sheet", true)
    @Test fun peopleLight() = capture("people", false)
    @Test fun peopleDark() = capture("people", true)
    @Test fun dayLight() = capture("column-day", false)
    @Test fun dayDark() = capture("column-day", true)
    @Test fun weekLight() = capture("column-week", false)
    @Test fun weekDark() = capture("column-week", true)
    @Test fun freeBusyLight() = capture("free-busy", false)
    @Test fun freeBusyDark() = capture("free-busy", true)
}
