package at.sw.bettercalendarm365.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.withTransaction
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.graph.DiscoveryReport
import at.sw.bettercalendarm365.graph.ListingCount
import at.sw.bettercalendarm365.graph.GraphClient
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h800dp-mdpi")
class AccountInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun diagnosticsShowsSourceCountsAndHintForMissingSharedGrant() {
        val scopes = mutableStateOf("User.Read")
        val report = DiscoveryReport(ListingCount(3, skipped = 1), ListingCount(1),
            mapOf("private-group-id" to ListingCount(0, error = "HTTP 403 · ErrorAccessDenied")), shared = 2, defaultError = "HTTP 404")
        val account = Account("lab", "Lab", "", "lab.example", discoveryReport = Json.encodeToString(report))
        compose.setContent { Diagnostics(listOf(account.copy(grantedScopes = scopes.value))) }
        for (line in listOf("Granted scopes · User.Read", "/me/calendars · 3 · Incomplete", "/me/calendar · HTTP 404",
            "Calendar groups · 1",
            "Group 1 · 0 · Incomplete · HTTP 403 · ErrorAccessDenied", "Shared calendars (including cached) · 2",
            "Skipped entries · 1")) compose.onNodeWithText(line).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("private-group-id", substring = true).assertDoesNotExist()
        val hint = compose.onNodeWithText("Shared calendars need", substring = true)
        hint.performScrollTo().assertIsDisplayed()
        for (scope in listOf("Calendars.ReadWrite.Shared", "https://graph.microsoft.com/Calendars.Read.Shared")) {
            compose.runOnIdle { scopes.value = "User.Read, $scope" }
            hint.assertDoesNotExist()
        }
    }

    @Test fun removeRequiresConfirmationForTheChosenAccount() {
        val accounts = listOf(Account("one", "Work", "", "work.example"), Account("two", "Lab", "", "lab.example"))
        val actions = mutableListOf<Pair<Action, Account>>()
        compose.setContent {
            AccountList(accounts, busy = false, add = {}) { action, account -> actions.add(action to account) }
        }

        fun openRemove(index: Int) = compose.onAllNodesWithText("Remove")[index].performScrollTo().performClick()
        openRemove(0)
        compose.onNodeWithText("Remove Work?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Remove Work?").assertDoesNotExist()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }

        openRemove(1)
        compose.onNodeWithText("Remove Lab?").assertIsDisplayed()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        compose.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText("Remove Lab?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(Action.REMOVE to accounts[1]), actions) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun addAccountSaveWaitsForBusyOperation() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        val release = CompletableDeferred<Unit>()
        try {
            val actions = AccountActions()
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent { CalendarApp(repo, actions) { error("Unexpected sign-in") } }
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.onNodeWithText("Accounts").performScrollTo().performClick()
            compose.onNodeWithText("Add account").performClick()
            val fields = compose.onAllNodes(hasSetTextAction())
            fields[0].performTextInput("Lab")
            fields[1].performTextInput(java.util.UUID.randomUUID().toString())
            fields[2].performTextInput("lab.example")
            compose.runOnIdle { actions.run { release.await() } }
            compose.onNodeWithText("Save account").performClick()
            compose.runOnIdle { release.complete(Unit) }
            compose.waitUntilExactlyOneExists(hasText("Lab"), 5000)
            assertEquals("lab.example", repo.accounts.first().single().tenant)
        } finally {
            release.complete(Unit)
            db.close()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun queuedSelectionSurvivesLeavingCalendars() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            val repo = CalendarRepository(db, app.auth, GraphClient())
            val account = Account("lab", "Lab", "", "lab.example", msalId = "fixture")
            val calendar = CalendarRow(account.key, "team", "Team", null, false, false, false)
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(calendar))
            val actions = AccountActions()
            compose.setContent { CalendarApp(repo, actions) { error("Unexpected sign-in") } }
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.onNodeWithText("Accounts").performScrollTo().performClick()
            compose.waitUntilExactlyOneExists(hasText("Calendars"), 5000)
            compose.onNodeWithText("Calendars").performClick()
            compose.waitUntilExactlyOneExists(hasText("Team"), 5000)
            compose.onNodeWithText("Team").assertIsOff()

            val locked = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val transaction = launch(Dispatchers.IO) {
                db.withTransaction {
                    locked.complete(Unit)
                    release.await()
                }
            }
            try {
                withTimeout(5000) { locked.await() }
                compose.onNodeWithText("Team").performClick()
                compose.onNodeWithText("Team").assertIsOff()
                compose.onNodeWithContentDescription("Back").performClick()
                compose.onNodeWithText("Team").assertDoesNotExist()
            } finally {
                release.complete(Unit)
                transaction.join()
            }
            withTimeout(5000) {
                repo.calendars(account.key).first { it.single().selected }
                actions.viewModelScope.coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.join() }
            }
            Unit
        } finally {
            db.close()
        }
    }
}
