package at.sw.bettercalendarm365.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.graph.CalendarService
import at.sw.bettercalendarm365.graph.GraphClient
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h800dp-mdpi")
class CalendarInteractionTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(ExperimentalTestApi::class)
    @Test fun descriptionSearchKeepsInputFocusAndNavigatesToDetailAndDay() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val prefs = app.getSharedPreferences("search", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            val account = Account("a", "Lab", "", "lab.example")
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(CalendarRow("a", "c", "Team", null, false, true, true)))
            val start = LocalDate.now().plusDays(4).atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant()
            db.events().put(listOf(Event("a", "c", "e", start.toEpochMilli(), start.plusSeconds(3600).toEpochMilli(),
                subject = "Workshop", searchText = "workshop", bodyText = "Résumé", bodySearchText = "resume")))
            val repo = CalendarRepository(db, app.auth, GraphClient())
            lateinit var dispatcher: OnBackPressedDispatcher
            val actions = AccountActions()
            compose.setContent {
                dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                CalendarApp(repo, actions) { error("Unexpected sign-in") }
            }
            fun search() = compose.onNodeWithContentDescription("Search").performClick()
            search()
            val input = compose.onNode(hasSetTextAction())
            input.performClick().performTextInput("re")
            input.assertIsFocused().performTextInput("sume")
            compose.waitUntilExactlyOneExists(hasText("No matching events"), 5000)
            compose.onNodeWithText("Search description").performClick()
            compose.waitUntilExactlyOneExists(hasText("Workshop"), 5000)
            compose.onNodeWithText("Workshop").performClick()
            compose.onNodeWithText("Event details").assertIsDisplayed()
            compose.onNodeWithText("Back").performClick()
            compose.onNodeWithText("Show in calendar").performClick()
            compose.waitUntilExactlyOneExists(hasText("Workshop") and hasText("09:00"), 5000)
            compose.onNodeWithText("Workshop").assertIsDisplayed()
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.onNodeWithText("Accounts").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.runOnIdle { dispatcher.onBackPressed() }
            input.assertTextContains("resume")
            compose.onNodeWithText("Workshop").assertIsDisplayed()
            compose.onNodeWithText("Search description").assertIsOn()
            assertTrue(prefs.getBoolean("description", false))
        } finally { db.close() }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun pagedMonthDrillDownAndSettingsReturnToThePreviousDateAndView() {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        val settings = app.getSharedPreferences("ui_settings", Context.MODE_PRIVATE)
        val previous = settings.all["continuous_month"] as? Boolean
        settings.edit().putBoolean("continuous_month", false).commit()
        try {
            val repo = CalendarRepository(db, app.auth, GraphClient())
            val actions = AccountActions()
            lateinit var dispatcher: OnBackPressedDispatcher
            compose.setContent {
                dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                CalendarApp(repo, actions) { error("Unexpected sign-in") }
            }
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.onNodeWithText("Month").performScrollTo().performClick()
            compose.waitUntilExactlyOneExists(hasText("15"), 5000)
            compose.onNodeWithTag("calendar-content").performTouchInput { swipeLeft(startX = width * .8f, endX = width * .2f) }
            compose.onNodeWithText("15").performClick()
            val date = LocalDate.now().plusMonths(1).withDayOfMonth(15)
            val heading = periodTitle(CalendarView.Day, date, java.util.Locale.US)
            for (screen in listOf("Accounts", "Diagnostics")) {
                compose.onNodeWithContentDescription("Menu").performClick()
                compose.onNodeWithText(screen).performScrollTo().performClick()
                compose.onNodeWithContentDescription("Back").performClick()
                compose.onNodeWithText(heading).assertIsDisplayed()
                compose.onNodeWithText("Day").assertIsDisplayed()
            }
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.onNodeWithText("Month").assertIsDisplayed()
            compose.onNodeWithText(date.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.US))).assertIsDisplayed()
        } finally {
            val edit = settings.edit()
            if (previous == null) edit.remove("continuous_month") else edit.putBoolean("continuous_month", previous)
            edit.commit()
            db.close()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun coldAgendaStopsAtTheThirtyDayBoundary() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            val account = Account("a", "Lab", "", "lab.example")
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(CalendarRow("a", "c", "Team", null, true, true, true)))
            val today = LocalDate.now()
            db.events().put(listOf(29L, 30L).map { offset ->
                val time = today.plusDays(offset).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                Event("a", "c", "$offset", time, time + 1000, subject = "Day $offset")
            })
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent { CalendarHome(repo, listOf(account), false, {}, {}, {}) }
            compose.waitUntilExactlyOneExists(hasText("Day 29"), 5000)
            compose.onNodeWithText("Day 30").assertDoesNotExist()
            compose.onNodeWithText("Show more days").performClick()
            compose.waitUntilExactlyOneExists(hasText("Day 30"), 5000)
        } finally { db.close() }
    }

    @Test fun agendaRequestsAnotherPageOnlyAfterScrolling() {
        val today = LocalDate.now()
        val zone = ZoneOffset.UTC
        var limit by mutableIntStateOf(30)
        var rows by mutableStateOf(emptyList<Entry>())
        compose.setContent {
            AgendaView(rows, DateWindow(today, today.plusDays(limit.toLong()), zone), {}, { limit += 30 })
        }
        compose.runOnIdle {
            assertEquals(30, limit)
            rows = List(20) { index ->
                val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
                Entry(Event("a", "c", "$index", start, start + 1000, subject = "Event $index"), "Team", null, "Lab")
            }
        }
        compose.runOnIdle { assertEquals(30, limit) }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(15).performTouchInput { swipeUp() }
        compose.runOnIdle { assertEquals(60, limit) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun agendaSearchAndTimeGridKeepScrollPositionAcrossDetail() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            val account = Account("a", "Lab", "", "lab.example")
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(CalendarRow("a", "c", "Team", null, true, true, true)))
            val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault())
            db.events().put(List(24) { hour ->
                val time = start.plusHours(hour.toLong()).toInstant().toEpochMilli()
                Event("a", "c", "$hour", time, time + 3_600_000, subject = "Slot $hour", searchText = "slot")
            })
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent { CalendarHome(repo, listOf(account), false, {}, {}, {}) }
            fun checkDetail(node: SemanticsNodeInteraction) {
                val before = node.getUnclippedBoundsInRoot().top
                node.performClick()
                compose.onNodeWithText("Event details").assertIsDisplayed()
                compose.onNodeWithText("Back").performClick()
                node.assertIsDisplayed()
                assertEquals(before, node.getUnclippedBoundsInRoot().top)
            }
            val list = compose.onNode(hasScrollToIndexAction())
            compose.waitUntilExactlyOneExists(hasText("Slot 0"), 5000)
            list.performScrollToIndex(19)
            checkDetail(compose.onNodeWithText("Slot 19"))
            for (view in listOf("Day", "Week")) {
                compose.onNodeWithContentDescription("Menu").performClick()
                compose.onNodeWithText(view).performClick()
                val late = compose.onNodeWithText("Slot 20")
                compose.waitUntilExactlyOneExists(hasText("Slot 20"), 5000)
                late.performScrollTo()
                checkDetail(late)
            }
            compose.onNodeWithContentDescription("Search").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("slot")
            compose.waitUntilAtLeastOneExists(hasText("Show in calendar"), 5000)
            list.performScrollToIndex(19)
            val visibleResult = compose.onAllNodes(hasText("Slot ", substring = true))[1].fetchSemanticsNode()
            val title = visibleResult.config[SemanticsProperties.Text].single { it.text.startsWith("Slot ") }.text
            checkDetail(compose.onNodeWithText(title))
        } finally { db.close() }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun extendedHitShowsOfflineCoverageAndBackKeepsExtendedResults() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork,
            shadowOf(org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()).apply { addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            val account = Account("a", "Lab", "", "lab.example", state = AccountState.SIGNED_IN)
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(CalendarRow("a", "c", "Team", null, true, true, true)))
            val date = LocalDate.now().plusMonths(14)
            val time = date.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val event = Event("a", "c", "extra", time, time + 3600_000, subject = "Remote event", searchText = "remote event")
            val state = SyncState("a", "c", windowStart = date.minusYears(1).toString(), windowEnd = date.toString())
            db.events().save(state)
            val auth = object : AccountAuth by app.auth {
                override suspend fun silent(account: Account, forceRefresh: Boolean) = Access("fixture", 1)
            }
            val service = object : CalendarService by GraphClient() {
                override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow, allowSchedule: Boolean,
                    include: (Event) -> Boolean) = listOf(event).filter { date >= window.first && date < window.until && include(it) }
            }
            val repo = CalendarRepository(db, auth, service)
            lateinit var dispatcher: OnBackPressedDispatcher
            compose.setContent {
                dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                CalendarHome(repo, listOf(account), false, {}, {}, {})
            }
            compose.onNodeWithContentDescription("Search").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("remote")
            compose.waitUntilExactlyOneExists(hasText("No matching events"), 5000)
            compose.onNodeWithText("Extend range").performClick()
            compose.waitUntilExactlyOneExists(hasText("Show in calendar"), 5000)
            compose.onNodeWithText("Show in calendar").performClick()
            val hint = hasText("This day is not saved offline", substring = true)
            compose.onNode(hint).assertIsDisplayed()
            compose.onNodeWithText("Remote event").assertIsDisplayed()
            db.events().save(state.copy(windowEnd = date.plusDays(1).toString()))
            compose.waitUntilDoesNotExist(hint, 5000)
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.onNode(hasSetTextAction()).assertTextContains("remote")
            compose.onNodeWithText("Remote event").assertIsDisplayed()
            Unit
        } finally { db.close() }
    }

    @Test fun monthScrollsOnShortDisplay() {
        val start = LocalDate.parse("2026-05-12").atStartOfDay(ZoneOffset.UTC)
        compose.setContent {
            Box(Modifier.height(220.dp)) { MonthView(emptyList(), start.toLocalDate(), start) {} }
        }
        val grid = compose.onNode(hasScrollToIndexAction())
        val scroll = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(scroll.maxValue() > 0f)
    }

    @Test fun timedDetailUsesExclusiveEndDate() {
        val start = LocalDate.parse("2026-05-12").atTime(23, 0).atZone(ZoneOffset.UTC)
        val event = Event("a", "c", "e", start.toInstant().toEpochMilli(), start.plusHours(1).toInstant().toEpochMilli())
        compose.setContent { EventDetail(Entry(event, "Team", null, "Lab"), start.zone) {} }
        compose.onNodeWithText("May 12, 2026 · 23:00 – 00:00").assertExists()
    }
}
