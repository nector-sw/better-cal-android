package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import at.sw.bettercalendarm365.data.*
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE-w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val first = LocalDate.parse("2026-11-30")
    private val zone = ZoneId.of("Europe/Vienna")
    private val now = first.atTime(10, 15).atZone(zone)
    private val columns = listOf("Ich", "Team").mapIndexed { i, name ->
        val id = i + 1L
        ColumnSelection(CalendarColumn(id, name, i), listOf(ColumnMember(id, "a", name)))
    }

    private fun entry(subject: String, column: String, from: Int, until: Int): Entry {
        fun instant(h: Int) = first.atStartOfDay(zone).plusHours(h.toLong()).toInstant().toEpochMilli()
        return Entry(Event("a", column, subject, instant(from), instant(until), subject),
            column, if (column == "Ich") "#396a99" else "#8c5868", "Labor")
    }
    private val rows = listOf(entry("Fachtagung", "Ich", -48, 41), entry("Planungswoche", "Team", 30, 180),
        entry("Entwurf", "Ich", 9, 10), entry("Freigabe", "Team", 11, 12),
        entry("Review", "Team", 33, 35), entry("Werkstatt", "Ich", 61, 63))

    private fun screen(dark: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent {
            CalendarTheme(dark = dark, dynamic = false) { Surface(Modifier.fillMaxSize()) { Column { content() } } }
        }
    }

    private fun capture(dark: Boolean, week: Boolean) {
        val night = entry("Nachtdienst", "Team", -2, 2)
        screen(dark) {
            if (week) WeekColumnGrid(columns, rows, first, now = now, open = {})
            else TimeGrid(rows + night, first, 1, first.atTime(1, 15).atZone(zone), {})
        }
        if (!week) compose.onNodeWithText("bis 02:00").performScrollTo().assertIsDisplayed()
        val name = if (week) "week-two-columns" else "day-overnight"
        compose.onRoot().captureRoboImage("$name-de-${if (dark) "dark" else "light"}.png")
    }

    @Test fun weekLight() = capture(false, true)
    @Test fun weekDark() = capture(true, true)
    @Test fun dayLight() = capture(false, false)
    @Test fun dayDark() = capture(true, false)

    @Test fun stripExpandsAndOpensOriginalEntry() {
        val bars = List(4) { entry("Serie $it", "Team", -2, 200) }
        var opened: Entry? = null
        screen { TimeGrid(bars, first, 7, now, { opened = it }) }
        compose.onNodeWithText("Serie 3").assertDoesNotExist()
        compose.onNodeWithText("+1").performClick()
        compose.onNodeWithText("Serie 3").performClick()
        assertEquals(bars.last(), opened)
        compose.onNodeWithText("Weniger anzeigen").performClick()
        compose.onNodeWithText("Serie 3").assertDoesNotExist()
    }

    @Test fun scrolledWeekKeepsTheDayAndColumnForCreation() {
        var heldDay: LocalDate? = null
        var slot: Pair<LocalDateTime, ColumnSelection>? = null
        val last = first.plusDays(6)
        screen { WeekColumnGrid(columns, rows, first, now = now, open = {},
            create = { time, column -> slot = time to column }, createDay = { heldDay = it }) }
        val header = compose.onNodeWithText("So. 6")
        header.performScrollTo().performTouchInput { longClick() }
        assertEquals(last, heldDay)
        compose.onNodeWithText("07:00").assertIsDisplayed()
        compose.onAllNodesWithTag("slots-$last")[1].performTouchInput { longClick(Offset(centerX, 40f)) }
        assertEquals(last.atTime(7, 30) to columns[1], slot)
    }
}
