package at.sw.bettercalendarm365.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.graph.CalendarService
import at.sw.bettercalendarm365.graph.GraphClient
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class CalendarFilterTest {
    @Test fun matchesAllNormalizedWordsAcrossNameAccountAndOwner() {
        val account = Account("a", "Labor", "", "lab.example")
        val rows = listOf("Straße", "Atelier").map {
            PickerRow(CalendarRow("a", it, it, null, true, false, true), account, "Équipe · team@lab.example")
        }
        for ((query, expected) in listOf("" to rows, "str" to rows.take(1), "STRASSE" to rows.take(1),
            "equipE   LABOR" to rows, "LAB.EXAMPLE até" to rows.drop(1), "str atelier" to emptyList())) {
            assertEquals(query, expected, filterCalendars(rows, query))
        }
    }
}

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h800dp-mdpi")
@OptIn(ExperimentalTestApi::class)
class CalendarPickerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun addPersonFromColumnUsesChosenAccountAndRenamedColumn() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val accounts = listOf(Account("a", "Lab", "", "lab.example"), Account("b", "Studio", "", "studio.example"))
            for (account in accounts) db.dao().insert(account)
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent { CalendarHome(repo, accounts, false, {}, {}, {}) }
            compose.onNodeWithText("+ Column").performClick()
            compose.waitUntilExactlyOneExists(hasText("Rename column"), 5000)
            compose.onNodeWithText("Rename column").performClick()
            compose.onNode(hasSetTextAction() and hasText("Column name")).performTextReplacement("Planning")
            compose.onNodeWithText("Save column").performClick()
            compose.onNodeWithText("Add person").performClick()
            compose.onNodeWithText("Studio").performClick()
            compose.onNode(hasSetTextAction() and hasText("Email address")).performTextInput("desk@studio.example")
            compose.onNode(hasText("Add person") and hasClickAction() and isEnabled()).performClick()
            compose.waitUntilExactlyOneExists(hasText("desk@studio.example") and isOn(), 5000)
            val column = db.columns().columns().first().single { it.column.name == "Planning" }
            assertEquals(setOf("b" to "person:desk@studio.example"), column.keys)
            assertTrue(repo.calendars("b").first().single().selected)
        }
    }

    @Test fun columnPickerFiltersTogglesAndSyncsThenOpensFromDayHeader() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val account = Account("a", "Work", "", "lab.example", msalId = "fixture", state = AccountState.SIGNED_IN)
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(CalendarRow("a", "lab", "Résumé", "#388b79", true, false, false),
                CalendarRow("a", "studio", "Studio", null, true, true, true)))
            val auth = object : AccountAuth by app.auth {
                override suspend fun silent(account: Account, forceRefresh: Boolean) = Access("token", 1)
            }
            val graph = object : CalendarService by GraphClient() {
                override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow, allowSchedule: Boolean,
                    include: (Event) -> Boolean): List<Event> {
                    val start = LocalDate.now().atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    return listOf(Event("a", calendar.id, "event", start, start + 3600000, subject = "Planning session"))
                }
            }
            val repo = CalendarRepository(db, auth, graph)
            compose.setContent { CalendarHome(repo, listOf(account), false, {}, {}, {}) }
            fun click(label: String) = compose.onNodeWithText(label).performClick()
            fun close() = compose.onNodeWithContentDescription("Close").performClick()
            fun search() = compose.onNode(hasSetTextAction())
            compose.waitUntilExactlyOneExists(hasText("Calendars · 1 ▾"), 5000)
            click("Calendars · 1 ▾")
            compose.waitUntilExactlyOneExists(hasSetTextAction(), 5000)
            search().assertIsFocused()
            compose.onNodeWithText("Rename column").assertDoesNotExist()
            close()
            click("+ Column")
            compose.waitUntilExactlyOneExists(hasSetTextAction(), 5000)
            search().assertIsFocused().performTextInput("res")
            compose.onNodeWithText("Studio").assertDoesNotExist()
            compose.onNodeWithText("Résumé").assertIsOff()
            search().performImeAction()
            compose.waitUntilExactlyOneExists(hasText("Résumé") and isOn(), 5000)
            close()
            compose.waitUntilExactlyOneExists(hasText("Planning session"), 5000)
            assertTrue(db.dao().snapshot("a").single { it.id == "lab" }.selected)
            assertEquals(setOf("a" to "lab"), db.columns().columns().first().last().keys)
            compose.onNodeWithContentDescription("Menu").performClick()
            click("Day")
            click("Column 2 ▾")
            search().assertIsFocused().performTextInput("res")
            compose.onNodeWithText("Studio").assertDoesNotExist()
            click("Résumé")
            close()
            compose.waitUntilExactlyOneExists(hasText("Unfiled ▾"), 5000)
            compose.onNodeWithText("Planning session").performScrollTo().assertIsDisplayed()
            assertTrue(db.dao().snapshot("a").single { it.id == "lab" }.selected)
            click("Column 2 ▾")
            search().assertIsFocused()
            compose.onNodeWithText("Résumé").assertIsOff()
            close()
            click("Calendars · 2 ▾")
            compose.onNodeWithText("Studio").assertIsNotEnabled()
            click("Résumé")
            compose.waitUntilExactlyOneExists(hasText("Résumé") and isOff(), 5000)
            assertFalse(db.dao().snapshot("a").single { it.id == "lab" }.selected)
            close()
            click("Column 2 ▾")
            click("Delete column")
            compose.waitUntilExactlyOneExists(hasText("Calendars · 1 ▾"), 5000)
            click("Calendars · 1 ▾")
            compose.onNodeWithText("Studio").assertIsEnabled().performClick()
            compose.waitUntilExactlyOneExists(hasText("Studio") and isOff(), 5000)
            Unit
        }
    }
}
