package at.sw.bettercalendarm365.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import org.robolectric.Robolectric
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h800dp-mdpi")
class LinkedNavigationTest {
    init { androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(org.robolectric.RuntimeEnvironment.getApplication()) }

    @get:Rule val compose = createEmptyComposeRule()

    @OptIn(ExperimentalTestApi::class)
    @Test fun tappingEventReturnsToUnfinishedAccountForm() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val db = (activity.application as CalendarApplication).db
            val event = Event("a", "c", "id", 0, 60_000, subject = "Linked event")
            runBlocking {
                db.dao().insert(Account("a", "Lab", "", "lab.example", msalId = "binding", state = AccountState.ERROR))
                db.dao().insertCalendars(listOf(CalendarRow("a", "c", "Team", null, true, true, true)))
                db.events().put(listOf(event))
            }
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.onNodeWithText("Accounts").performScrollTo().performClick()
            compose.onNodeWithText("Add account").performClick()
            compose.onAllNodes(hasSetTextAction())[0].performTextInput("Unfinished")
            compose.runOnIdle {
                controller.newIntent(eventIntent(activity, event))
            }
            compose.waitUntilExactlyOneExists(hasText("Linked event"), 5000)
            compose.onNode(hasText("Back") and hasAnyAncestor(isDialog())).performClick()
            compose.onNodeWithText("Unfinished").assertIsDisplayed()
        }
    }
}
