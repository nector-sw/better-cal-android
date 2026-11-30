package at.sw.bettercalendarm365.ui

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.graph.*
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.time.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE-w393dp-h800dp-mdpi")
class MonthInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun eventDayAndCreateHaveSeparateTargets() {
        val day = MonthFixture.first
        var opened = ""
        var chosen: LocalDate? = null
        var created: LocalDate? = null
        compose.setContent {
            MonthView(MonthFixture.rows, day, MonthFixture.now, { created = it }, open = { opened = it.event.subject },
                continuous = false) { chosen = it }
        }
        val bar = compose.onAllNodesWithText("Projektwoche").onLast()
        bar.performScrollTo().performTouchInput { click() }
        compose.runOnIdle { assertEquals("Projektwoche", opened); assertNull(chosen) }
        bar.performTouchInput { longClick(percentOffset(.9f, .5f)) }
        compose.runOnIdle { assertEquals(day.plusDays(2), created) }
        compose.onNodeWithText("~ 09:00 Labor").performClick()
        compose.runOnIdle { assertEquals("Labor", opened) }
        compose.onNodeWithText("+2").performTouchInput { click() }
        compose.runOnIdle { assertEquals(day, chosen) }
        compose.onNodeWithText("+2").performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(day, created) }
    }

    @Test fun monthJumpKeepsRowsUntilNewWindowEmits() {
        var day by mutableLongStateOf(1)
        val pending = MutableSharedFlow<List<Entry>>(replay = 1)
        val initial = flowOf(MonthFixture.rows)
        var displayed: List<Entry>? = null
        compose.setContent {
            val rows = calendarRows(CalendarView.Month, day, true, if (day == 1L) initial else pending)
            SideEffect { displayed = rows }
        }
        compose.runOnIdle { assertEquals(MonthFixture.rows, displayed); day++ }
        compose.runOnIdle { assertEquals(MonthFixture.rows, displayed); pending.tryEmit(emptyList()) }
        compose.runOnIdle { assertEquals(emptyList<Entry>(), displayed) }
    }

    private fun withViewport(fetch: suspend (DateWindow) -> List<Event>, check: () -> Unit) = runBlocking {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork,
            shadowOf(ShadowNetworkCapabilities.newInstance()).apply { addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
        try {
            val account = Account("a", "Lab", "", "lab.example", state = AccountState.SIGNED_IN, msalId = "fixture")
            db.dao().insert(account)
            db.dao().insertCalendars(listOf(CalendarRow("a", "c", "Team", null, true, true, true)))
            db.events().save(SyncState("a", "c", "2024-01-01", "2025-01-01"))
            val auth = object : AccountAuth by app.auth {
                override suspend fun silent(account: Account, forceRefresh: Boolean) = Access("fixture", 1)
            }
            val graph = object : CalendarService by GraphClient() {
                override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow,
                    allowSchedule: Boolean, include: (Event) -> Boolean) = fetch(window)
            }
            val repo = CalendarRepository(db, auth, graph)
            val clock = Clock.fixed(MonthFixture.now.toInstant(), MonthFixture.now.zone)
            compose.setContent { CalendarHome(repo, listOf(account), false, {}, {}, {}, clock = clock) }
            compose.onNodeWithContentDescription("Menü").performClick()
            compose.onNodeWithText("Monat").performScrollTo().performClick()
            check()
        } finally { db.close() }
    }

    @Test fun dayAndWeekFetchAfterLeavingPendingMonth() {
        val windows = java.util.concurrent.CopyOnWriteArrayList<DateWindow>()
        withViewport({ w ->
            windows += w
            if (w.until > w.first.plusWeeks(1)) awaitCancellation()
            emptyList()
        }) {
            compose.waitUntil(5000) { windows.isNotEmpty() }
            compose.onNodeWithText("30").performClick()
            val day = MonthFixture.first
            compose.waitUntil(5000) { windows.any { it.first == day && it.until == day.plusDays(1) } }
            compose.onNodeWithContentDescription("Menü").performClick()
            compose.onNodeWithText("Woche").performScrollTo().performClick()
            compose.waitUntil(5000) { windows.any { it.first in day..day.plusDays(1) && it.until == day.plusWeeks(1) } }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun viewportFailureOffersRetryAndClearsAfterSuccess() {
        val windows = java.util.concurrent.CopyOnWriteArrayList<DateWindow>()
        withViewport({ window ->
            windows += window
            if (windows.size == 1) throw java.io.IOException()
            emptyList()
        }) {
            val notice = "Zeitraum konnte nicht geladen werden"
            compose.waitUntilExactlyOneExists(hasText(notice), 5000)
            compose.onNodeWithText("Erneut versuchen").performClick()
            compose.waitUntil(5000) { windows.size == 2 }
            compose.runOnIdle { assertEquals(windows.first(), windows.last()) }
            compose.waitUntilDoesNotExist(hasText(notice), 5000)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun viewportFailureNoticeCanBeDismissed() {
        withViewport({ throw java.io.IOException() }) {
            val notice = "Zeitraum konnte nicht geladen werden"
            compose.waitUntilExactlyOneExists(hasText(notice), 5000)
            compose.onNodeWithContentDescription("Hinweis ausblenden").performClick()
            compose.waitUntilDoesNotExist(hasText(notice), 5000)
        }
    }

    @Test fun pullRefreshRetriesAndReloadsVisibleMonth() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        withViewport({
            if (calls.incrementAndGet() == 1) throw java.io.IOException()
            emptyList()
        }) {
            compose.waitUntil(5000) { calls.get() == 1 }
            for (expected in 2..3) {
                compose.onNodeWithText("Mo.").performTouchInput { swipe(center, center.copy(y = center.y + 250.dp.toPx())) }
                compose.waitUntil(5000) { calls.get() == expected }
            }
        }
    }

    @Test fun scrollingExtendsBothEndsAndJumpReturnsToToday() {
        val day = MonthFixture.first
        var request by mutableIntStateOf(0)
        var target by mutableStateOf(day)
        var range: Pair<LocalDate, LocalDate>? = null
        var month: YearMonth? = null
        compose.setContent {
            MonthView(emptyList(), day, MonthFixture.now, jumpTo = target, jumpRequest = request,
                onVisibleMonth = { month = it }, onVisibleRange = { from, until -> range = from to until }) {}
        }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(0)
        compose.runOnIdle { assertEquals(day.minusWeeks(110), range?.first) }
        list.performScrollToIndex(0)
        compose.runOnIdle { assertEquals(day.minusWeeks(220), range?.first) }
        list.performScrollToIndex(435)
        compose.runOnIdle { assertTrue(range!!.first > day.plusYears(2)); request++ }
        compose.runOnIdle { assertEquals(day.minusWeeks(1), range?.first); assertEquals(YearMonth.of(2026, 12), month) }
        compose.runOnIdle { target = day.plusYears(15) }
        compose.runOnIdle { assertTrue(target in range!!.first..<range!!.second) }
    }
}
