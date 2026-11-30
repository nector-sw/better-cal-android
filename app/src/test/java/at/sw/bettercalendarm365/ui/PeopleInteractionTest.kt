package at.sw.bettercalendarm365.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.graph.GraphClient
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h800dp-mdpi")
@OptIn(ExperimentalTestApi::class)
class PeopleInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun addPersonThenCreateColumnWithThatCalendar() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val repo = CalendarRepository(db, app.auth, GraphClient())
            val actions = AccountActions()
            db.dao().insert(Account("a", "Lab", "", "lab.example", msalId = "fixture"))
            val own = CalendarRow("a", "own", "My calendar", null, true, true, true)
            db.dao().insertCalendars(listOf(own))
            db.events().put(listOf(Event("a", "own", "e", 0, 1, organizerName = "Büro", organizerAddress = "desk@lab.example")))
            compose.setContent { CalendarApp(repo, actions) { error("Unexpected sign-in") } }
            fun menu(item: String) {
                compose.onNodeWithContentDescription("Menu").performClick()
                compose.onNodeWithText(item).performScrollTo().performClick()
            }
            menu("Accounts")
            compose.waitUntilExactlyOneExists(hasText("Calendars"), 5000)
            compose.onNodeWithText("Calendars").performClick()
            compose.onNodeWithText("Add person").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("buro")
            compose.waitUntilExactlyOneExists(hasText("Büro · desk@lab.example"), 5000)
            compose.onNodeWithText("Büro · desk@lab.example").performClick()
            compose.onNode(hasText("Add person") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntilExactlyOneExists(hasText("Büro"), 5000)
            assertTrue(repo.calendars("a").first().single { it.isPerson }.selected)
            repeat(2) { compose.onNodeWithContentDescription("Back").performClick() }
            menu("Manage columns")
            compose.onNodeWithText("+ Column").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("Design")
            compose.onNodeWithText("Büro").performClick()
            compose.onNodeWithText("Save column").performClick()
            compose.waitUntilExactlyOneExists(hasText("Design"), 5000)
            assertEquals(setOf("a" to "person:desk@lab.example"), db.columns().columns().first().last().keys)
        }
    }

    @Test fun chipsScopeAgendaButSearchIncludesUnassignedCalendars() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val repo = CalendarRepository(db, app.auth, GraphClient())
            db.dao().insert(Account("a", "Lab", "", "lab.example"))
            val today = java.time.LocalDate.now()
            val start = today.atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            for (id in listOf("one", "two", "three")) {
                db.dao().insertCalendars(listOf(CalendarRow("a", id, id, null, true, false, true)))
                db.events().put(listOf(Event("a", id, id, start, start + 3_600_000,
                    subject = "Meeting $id", searchText = "meeting $id")))
            }
            db.columns().save(0, "Studio", setOf("a" to "one"), "Column")
            db.columns().save(null, "Planning", setOf("a" to "two"), "Column")
            val actions = AccountActions()
            compose.setContent { CalendarApp(repo, actions) { error("Unexpected sign-in") } }
            compose.waitUntilExactlyOneExists(hasText("Studio + Planning"), 5000)
            compose.onNodeWithText("Meeting one").assertIsDisplayed()
            compose.onNodeWithText("Meeting two").assertIsDisplayed()
            compose.onNodeWithText("Meeting three").assertDoesNotExist()
            compose.onNodeWithText("Studio + Planning").performClick()
            compose.onNodeWithText("Studio").assertIsOn().performClick()
            compose.onNodeWithText("Studio").assertIsOff()
            compose.onNode(isPopup()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }
            compose.onNodeWithText("Meeting three").assertDoesNotExist()
            compose.onNodeWithText("Meeting one").assertDoesNotExist()
            compose.onNodeWithText("Meeting two").assertIsDisplayed()
            compose.onNodeWithContentDescription("Search").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("three")
            compose.waitUntilExactlyOneExists(hasText("Meeting three"), 5000)
            compose.onNodeWithText("Show in calendar").performClick()
            compose.waitUntilExactlyOneExists(hasText("Meeting three"), 5000)
            compose.onNodeWithText("Day").assertIsDisplayed()
            compose.onNodeWithText("Meeting three").assertIsDisplayed()
            // The search target receives a temporary day column, without changing the persisted layout.
            assertEquals(2, db.columns().columns().first().size)
        }
    }
}
