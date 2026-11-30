package at.sw.bettercalendarm365.ui

import androidx.compose.runtime.*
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
