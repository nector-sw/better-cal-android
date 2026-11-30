package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.graph.GraphClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking

class VisibleCalendarTest {
    @Test fun visibleUnionIncludesUnfiledSelections() {
        val a = "a" to "team"
        val b = "b" to "team"
        val unfiled = "a" to "unassigned"
        val columns = listOf(ColumnSelection(CalendarColumn(1, "First", 0), listOf(ColumnMember(1, a.first, a.second))),
            ColumnSelection(CalendarColumn(2, "Second", 1), listOf(ColumnMember(2, a.first, a.second),
                ColumnMember(2, b.first, b.second), ColumnMember(2, "a", "inactive"))))
        val selected = setOf(a, b, unfiled)
        for ((ids, keys) in listOf(setOf(1L) to setOf(a, unfiled), setOf(1L, 2L) to selected,
            setOf(2L, 9L) to selected, setOf(9L) to setOf(unfiled), emptySet<Long>() to setOf(unfiled))) {
            val grid = gridColumns(columns, ids, selected, "Unfiled")
            assertEquals(ids.toString(), keys, grid.flatMap { it.keys }.toSet().intersect(selected))
        }
    }

    @Test fun hiddenIdsAllowNewColumnsAndRecoverFromDeletion() {
        assertEquals(setOf(2L, 3L), visibleColumnIds(setOf(1L, 2L, 3L), setOf(1L)))
        assertEquals(setOf(1L), visibleColumnIds(setOf(1L), setOf(1L, 7L)))
    }

    @Test fun columnTargetRequiresSelectedWritableMembership() {
        val row = CalendarRow("a", "first", "First", null, true, true, true)
        val column = ColumnSelection(CalendarColumn(1, "Team", 0), listOf(ColumnMember(1, "a", "first")))
        for (invalid in listOf(row.copy(selected = false), row.copy(canEdit = false), row.copy(accountKey = "b"))) {
            assertEquals(null, columnCreateTarget(column, listOf(invalid)))
            assertEquals("a" to "first", columnCreateTarget(column, listOf(invalid, row)))
        }
    }

}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h800dp-mdpi")
@OptIn(ExperimentalTestApi::class)
class LayoutInteractionTest {
    @get:Rule val compose = createComposeRule()

    private val clock = java.time.Clock.fixed(java.time.Instant.parse("2026-11-30T09:38:00Z"), java.time.ZoneOffset.UTC)

    private fun navigate(label: String) {
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    @Test fun layoutAndVisibleColumnsSurviveReopening() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            db.columns().save(0, "First", emptySet(), "Default")
            db.columns().save(null, "Second", emptySet(), "Default")
            val repo = CalendarRepository(db, app.auth, GraphClient())
            val actions = AccountActions()
            var incarnation by mutableIntStateOf(0)
            compose.setContent { key(incarnation) { CalendarApp(repo, actions) { error("Unexpected sign-in") } } }
            compose.waitUntilExactlyOneExists(hasText("First + Second"), 5000)
            compose.onNodeWithText("First + Second").performClick()
            compose.onNodeWithText("First").assertIsOn().performClick()
            compose.onNode(hasText("Second") and isToggleable()).assertIsOn().performClick()
            compose.onNode(hasText("Second") and isToggleable()).assertIsOn()
            compose.onNodeWithText("First").assertIsOff()
            compose.onNodeWithText("Manage columns").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            navigate("Settings")
            compose.onNodeWithText("Calendar bar at the top (default)").assertIsSelected()
            compose.onNodeWithText("Scroll months continuously").assertIsOn().performClick()
            compose.onNodeWithText("Column dock at the bottom").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.runOnIdle { incarnation++ }
            compose.waitUntilExactlyOneExists(hasContentDescription("First"), 5000)
            compose.onNodeWithContentDescription("First").assertIsOff().performClick()
            compose.onNodeWithContentDescription("Second").assertIsOn()
            compose.onNodeWithText("+ Column").assertDoesNotExist()
            compose.onNodeWithContentDescription("Edit column").performClick()
            compose.onNodeWithText("+ Column").assertExists()
            compose.onNodeWithText("Manage columns").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            navigate("Settings")
            compose.onNodeWithText("Scroll months continuously").assertIsOff()
            compose.onNodeWithText("Column dock at the bottom").assertIsSelected()
            compose.onNodeWithText("Calendar bar at the top (default)").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("First + Second").assertIsDisplayed()
            Unit
        }
    }

    @Test fun drawerGroupsAccountCalendarsAndUpdatesGlobalSelection() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val account = Account("a", "Office", "", "lab.example")
            db.dao().insert(account)
            val own = CalendarRow("a", "own", "My calendar", null, true, true, true)
            db.dao().insertCalendars(listOf(own, own.copy(id = "shared", name = "Workshop", hasExternalOwner = true),
                personCalendar("a", Contact("team@lab.example", "Studio"))))
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent { CalendarHome(repo, listOf(account), false, {}, {}, {}, clock = clock) }
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.waitUntilExactlyOneExists(hasText("My calendar"), 5000)
            compose.onNodeWithText("Own").assertIsDisplayed()
            compose.onNodeWithText("Shared with me").assertIsDisplayed()
            compose.onNodeWithText("Studio").assertIsOn()
            compose.onNodeWithText("My calendar").assertIsOn().performClick()
            compose.waitUntilExactlyOneExists(hasText("My calendar") and isOff(), 5000)
            assertEquals(false, db.dao().isSelected("a", "own"))
            compose.onNodeWithText("Office").performClick()
            compose.onNodeWithText("My calendar").assertDoesNotExist()
            Unit
        }
    }

    @Test fun pullingCalendarContentCallsRefresh() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val repo = CalendarRepository(db, app.auth, GraphClient())
            var calls = 0
            compose.setContent { CalendarHome(repo, emptyList(), false, { calls++ }, {}, {}, clock = clock) }
            compose.waitUntilExactlyOneExists(hasText("No events in this period."), 5000)
            compose.onNodeWithTag("calendar-content").performTouchInput { swipeDown() }
            compose.runOnIdle { assertEquals(1, calls) }
        }
    }

    @Test fun continuousMonthReportsItsTitleJumpsToTodayAndRefreshesFromWeekdays() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val repo = CalendarRepository(db, app.auth, GraphClient())
            var calls = 0
            compose.setContent { CalendarHome(repo, emptyList(), false, { calls++ }, {}, {}, clock = clock) }
            navigate("Month")
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToIndex(135)
            compose.onNodeWithText("June 2027").assertIsDisplayed()
            compose.onNodeWithContentDescription("Today").performClick()
            compose.onNodeWithText("December 2026").assertIsDisplayed()
            compose.onNodeWithText("30").assertIsDisplayed()
            compose.onNodeWithText("December 2026").performClick()
            compose.onNode((hasContentDescription("December 30", substring = true) or hasText("December 30", substring = true))
                and hasClickAction()).performClick()
            compose.onNodeWithText("OK").performClick()
            compose.onNodeWithText("January 2027").assertIsDisplayed()
            compose.onNodeWithText("Sun").performTouchInput {
                swipe(center, center.copy(y = center.y + 250.dp.toPx()))
            }
            compose.runOnIdle { assertEquals(1, calls) }
            compose.onNodeWithContentDescription("New event").performClick()
            compose.onAllNodesWithText("Dec 30, 2026").onFirst().assertExists()
            compose.onNodeWithText("Back").performClick()
            navigate("Day")
            compose.onNodeWithText("Wed, Dec 30").assertIsDisplayed()
            Unit
        }
    }

    @Test fun shortMonthSwipesAdvanceThroughConsecutiveMonths() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val repo = CalendarRepository(db, app.auth, GraphClient())
            val midNovember = java.time.Clock.offset(clock, java.time.Duration.ofDays(-15))
            compose.setContent {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.height(300.dp)) {
                    CalendarHome(repo, emptyList(), false, {}, {}, {}, clock = midNovember)
                }
            }
            navigate("Month")
            val title = compose.onNodeWithText("November 2026")
            title.assertIsDisplayed()
            for (month in listOf("December 2026", "January 2027", "February 2027")) {
                compose.onNodeWithTag("calendar-content").performTouchInput { swipeLeft() }
                compose.onNodeWithText(month).assertIsDisplayed()
                compose.onNodeWithText(month.take(3) + " 1").assertIsDisplayed()
            }
        }
    }

    @Test fun scrolledMonthSuppliesDraftAndDayAndWeekDates() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent { CalendarHome(repo, emptyList(), false, {}, {}, {}, clock = clock) }
            navigate("Month")
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(135)
            compose.onNodeWithText("June 2027").assertIsDisplayed()
            compose.onNodeWithContentDescription("New event").performClick()
            compose.onAllNodesWithText("Jun 1, 2027").onFirst().assertExists()
            compose.onNodeWithText("Back").performClick()
            navigate("Day")
            compose.onNodeWithText("Tue, Jun 1").assertIsDisplayed()
            navigate("Month")
            navigate("Week")
            compose.onNodeWithText(periodTitle(CalendarView.Week, java.time.LocalDate.of(2027, 6, 1), java.util.Locale.US)).assertIsDisplayed()
            Unit
        }
    }

    @Test fun swipeMovesOnePeriodAcrossCalendarViewsAndTodayResetsIt() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            db.columns().save(0, "One", emptySet(), "Default")
            db.columns().save(null, "Two", emptySet(), "Default")
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent {
                val settings = rememberUiSettings()
                LaunchedEffect(settings) { settings.scrollMonths(false) }
                CalendarHome(repo, emptyList(), false, {}, {}, {}, settings = settings, clock = clock)
            }
            val today = java.time.LocalDate.now(clock)
            for ((view, next) in listOf(CalendarView.Day to today.plusDays(1), CalendarView.Week to today.plusWeeks(1),
                CalendarView.Month to today.plusMonths(1))) {
                navigate(view.name)
                val header = periodTitle(view, today, java.util.Locale.US)
                compose.waitUntilExactlyOneExists(hasText(header), 5000)
                val content = compose.onNodeWithTag("calendar-content")
                if (view == CalendarView.Week) {
                    // With two columns the first swipe reveals the rest of the current week.
                    content.performTouchInput { swipeLeft(startX = width * .8f, endX = width * .2f, durationMillis = 600) }
                    compose.onNodeWithText(header).assertIsDisplayed()
                }
                content.performTouchInput { swipeLeft(startX = width * .8f, endX = width * .2f) }
                compose.onNodeWithText(periodTitle(view, next, java.util.Locale.US)).assertIsDisplayed()
                compose.onNodeWithContentDescription("Today").performClick()
                compose.onNodeWithText(header).assertIsDisplayed()
            }
            Unit
        }
    }

    @Test fun longPressDateCreatesAllDayDraftAndCanOpenDay() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build().useDatabase { db ->
            val repo = CalendarRepository(db, app.auth, GraphClient())
            compose.setContent {
                val settings = rememberUiSettings()
                LaunchedEffect(settings) { settings.scrollMonths(false) }
                CalendarHome(repo, emptyList(), false, {}, {}, {}, settings = settings, clock = clock)
            }
            navigate("Month")
            compose.onNodeWithText("15").performTouchInput { longClick() }
            compose.onNodeWithText("New all-day event").performClick()
            compose.onNodeWithText("All day").assertIsOn()
            compose.onNodeWithText("Nov 15, 2026").assertExists()
            compose.onNodeWithText("Nov 16, 2026").assertExists()
            compose.onNodeWithText("Back").performClick()
            compose.onNodeWithText("15").performTouchInput { longClick() }
            compose.onNodeWithText("Open day").performClick()
            compose.onNodeWithText("Day").assertIsDisplayed()
            compose.onNodeWithText("Day").performClick()
            compose.onNode(isDialog()).assertExists()
            compose.onNode((hasContentDescription("November 24", substring = true) or hasText("November 24", substring = true))
                and hasClickAction()).performClick()
            compose.onNodeWithText("OK").performClick()
            compose.onNodeWithText("Tue, Nov 24").assertIsDisplayed()
            compose.onNodeWithText("Tue 24").performTouchInput { longClick() }
            compose.onNodeWithText("New event").performClick()
            compose.onNodeWithText("All day").assertIsOff()
            Unit
        }
    }
}
