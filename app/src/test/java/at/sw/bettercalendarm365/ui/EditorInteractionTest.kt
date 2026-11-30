package at.sw.bettercalendarm365.ui

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.graph.*
import java.time.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h800dp-mdpi")
class EditorInteractionTest {
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app = RuntimeEnvironment.getApplication() as CalendarApplication
    private val db = Room.inMemoryDatabaseBuilder(app, CalendarDatabase::class.java).build()
    private val account = Account("a", "Lab", "", "lab.example", upn = "owner@lab.example")
    private val cal = CalendarRow("a", "c", "Project", null, true, true, true)
    private val time = ZonedDateTime.now().plusHours(1)
    private val row = Event("a", "c", "one", time.toInstant().toEpochMilli(), time.plusHours(1).toInstant().toEpochMilli(),
        subject = "Workshop", type = "occurrence", seriesMasterId = "master", isOrganizer = true)
    private val writes = mutableListOf<EventWrite>()
    private var latest = row
    private var fail = false

    private fun home() = runBlocking {
        db.dao().insert(account)
        db.dao().insertCalendars(listOf(cal))
        db.events().put(listOf(latest))
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork,
            shadowOf(ShadowNetworkCapabilities.newInstance()).apply { addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        val auth = object : AccountAuth by app.auth {
            override suspend fun silent(account: Account, forceRefresh: Boolean) = Access("fixture", 1)
        }
        val graph = object : CalendarService by GraphClient() {
            override suspend fun event(token: String, calendar: CalendarRow, id: String) =
                if (id == "master") latest.copy(eventId = id, type = "seriesMaster", subject = "Weekly workshop") else latest
            override suspend fun mutate(token: String, calendar: CalendarRow, write: EventWrite): Event? {
                if (fail) throw GraphFailure(403, detail = "Denied")
                writes.add(write)
                return latest.copy(accountId = calendar.accountKey, calendarId = calendar.id, subject = write.body?.get("subject")?.jsonPrimitive?.content ?: latest.subject)
            }
            override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow, allowSchedule: Boolean,
                include: (Event) -> Boolean) = listOf(latest)
        }
        val repository = CalendarRepository(db, auth, graph)
        val actions = AccountActions()
        compose.setContent { CalendarApp(repository, actions) { error("Unexpected sign-in") } }
        compose.waitUntilExactlyOneExists(hasText("Workshop", substring = true), 5000)
    }
    // Dispose the Compose rule and its Room collectors before closing the database.
    @get:Rule(order = 0) val databaseLifetime = object : org.junit.rules.ExternalResource() {
        override fun after() = db.close()
    }

    @Test fun cancelledReceivedMeetingIsRemovedImmediatelyWithoutMail() {
        latest = row.copy(isCancelled = true, isOrganizer = false, organizerAddress = "host@lab.example",
            attendees = Json.encodeToString(listOf(Attendee("", account.upn!!, "required", ""))))
        home()
        compose.onNodeWithText("Workshop", substring = true).performClick()
        compose.waitUntilExactlyOneExists(hasText("Remove from calendar"), 5000)
        compose.onNodeWithText("Remove from calendar").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("New event"), 5000)
        val write = writes.single()
        assertEquals("DELETE", write.method)
        assertEquals("one", write.id)
        assertTrue(write.recipients.isEmpty())
    }

    @Test fun receivedMeetingEditorSavesOnlyPersonalFieldsWithoutMail() {
        latest = row.copy(isOrganizer = false, organizerAddress = "host@lab.example",
            attendees = Json.encodeToString(listOf(Attendee("", account.upn!!, "required", ""))))
        home()
        compose.onNodeWithText("Workshop").performClick()
        compose.waitUntilExactlyOneExists(hasText("Edit"), 5000)
        compose.onNodeWithText("Edit").performScrollTo().performClick()
        compose.onNodeWithText("Only this event").performClick()
        compose.waitUntilExactlyOneExists(hasText("Categories"), 5000)
        for (label in listOf("Subject", "Add attendees", "Start", "Location", "Description"))
            compose.onNodeWithText(label).assertDoesNotExist()
        compose.onNodeWithText("Categories").performTextInput("Work")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("New event"), 5000)
        assertEquals("""{"categories":["Work"]}""", writes.single().body.toString())
        assertTrue(writes.single().recipients.isEmpty())
    }

    @Test fun fabSavesConfirmedDraftAndFailureKeepsText() {
        home()
        compose.onNodeWithContentDescription("New event").performClick()
        compose.onNodeWithText("Subject").performTextInput("Review")
        fail = true
        compose.onNodeWithText("Save").performClick()
        compose.waitUntilExactlyOneExists(hasText("Confirm sending"), 5000)
        compose.onNodeWithText(account.upn!!).assertExists()
        compose.onNodeWithText("Send").performClick()
        compose.waitUntilExactlyOneExists(hasText("Graph HTTP 403 · Denied"), 5000)
        compose.onNodeWithText("Subject").assertTextContains("Review")
        fail = false
        compose.onNodeWithText("Save").performClick()
        compose.waitUntilExactlyOneExists(hasText("Send"), 5000)
        compose.onNodeWithText("Send").performClick()
        compose.waitUntilExactlyOneExists(hasText("Review"), 5000)
        assertEquals("POST", writes.single().method)
        assertEquals("Review", writes.single().body!!["subject"]!!.jsonPrimitive.content)
    }

    @Test fun editFromDetailLoadsMasterBeforeDiff() {
        home()
        compose.onNodeWithText("Workshop").performClick()
        compose.waitUntilExactlyOneExists(hasText("Edit") and hasClickAction(), 5000)
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("Entire series").performClick()
        compose.waitUntilExactlyOneExists(hasText("Subject"), 5000)
        compose.onNodeWithText("Subject").assertTextContains("Weekly workshop").performTextReplacement("Changed")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("New event"), 5000)
        assertEquals("master", writes.single().id)
        assertEquals("""{"subject":"Changed"}""", writes.single().body.toString())
    }

    @Test fun lastWritableCalendarAndConfirmationPreferenceSurviveReopeningEditor() {
        val other = account.copy(key = "b", label = "Studio", upn = "studio@lab.example")
        runBlocking {
            db.dao().insert(other)
            db.dao().insertCalendars(listOf(cal.copy(accountKey = "b", name = "Design"),
                cal.copy(accountKey = "b", id = "other", name = "Read only", canEdit = false)))
        }
        home()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Settings").performScrollTo().performClick()
        compose.onNodeWithText("Confirm before sending").assertIsOn().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("New event").performClick()
        compose.waitUntilExactlyOneExists(hasText("Lab · Project"), 5000)
        compose.onNodeWithText("Lab · Project").performClick()
        compose.onNodeWithText("Studio").assertExists()
        compose.onNodeWithText("Read only").assertDoesNotExist()
        compose.onNodeWithText("Design").performClick()
        compose.onNodeWithText("Subject").performTextInput("Design review")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("New event"), 5000)
        assertEquals(listOf(other.upn), writes.single().recipients)
        compose.onNodeWithContentDescription("New event").performClick()
        compose.waitUntilExactlyOneExists(hasText("Studio · Design"), 5000)
    }

    @Test fun attendeeCanReplyToOccurrenceWithoutMail() {
        latest = row.copy(isOrganizer = false, organizerAddress = "org@lab.example", responseStatus = "accepted")
        home()
        compose.onNodeWithText("Workshop").performClick()
        compose.waitUntilExactlyOneExists(hasText("Edit"), 5000)
        compose.waitUntilExactlyOneExists(hasText("Accept"), 5000)
        compose.onNodeWithText("Accept").assertIsSelected()
        compose.onNodeWithText("Send response").performClick()
        compose.onNodeWithText("Tentatively accept").performScrollTo().performClick()
        compose.onNodeWithText("Only this event").performClick()
        compose.waitUntilExactlyOneExists(hasContentDescription("New event"), 5000)
        assertEquals("one", writes.single().id)
        assertEquals(Reply.Tentative, writes.single().reply)
        assertEquals("""{"sendResponse":false}""", writes.single().body.toString())
    }

    @Test fun holdingSecondDayColumnOpensItsEditableCalendar() {
        home()
        runBlocking {
            db.dao().insertCalendars(listOf(cal.copy(id = "room", name = "Room", isDefault = false)))
            db.columns().save(0, "First", setOf("a" to "c"), "Column")
            db.columns().save(null, "Second", setOf("a" to "room"), "Column")
        }
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Day").performScrollTo().performClick()
        val slots = hasTestTag("slots-${LocalDate.now()}")
        compose.waitUntilNodeCount(slots, 2, 5000)
        compose.onAllNodes(slots)[1].performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, 40f)) }
        compose.waitUntilExactlyOneExists(hasText("Lab · Room"), 5000)
        compose.onNodeWithText("07:30").assertExists()
    }

    @Test fun weekColumnWithoutSelectedWritableMemberRequiresChoice() {
        home()
        runBlocking {
            db.dao().insertCalendars(listOf(cal.copy(id = "room", name = "Room", selected = false)))
            db.columns().save(0, "First", setOf("a" to "c"), "Column")
            db.columns().save(null, "Second", setOf("a" to "room"), "Column")
        }
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Week").performScrollTo().performClick()
        val first = weekStart(LocalDate.now(), java.util.Locale.US)
        val slots = hasTestTag("slots-$first")
        compose.waitUntilNodeCount(slots, 2, 5000)
        compose.onAllNodes(slots)[1].performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, 40f)) }
        compose.waitUntilExactlyOneExists(hasText("Choose calendar"), 5000)
        compose.onNodeWithText("Subject").performTextInput("Planning")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Choose calendar").performClick()
        compose.onNodeWithText("Project").performClick()
        compose.onNodeWithText("Save").assertIsEnabled()
    }

    @Test fun editorUsesAttendeesAndAppliesSuggestedTimeToDraft() {
        val day = LocalDate.now().plusDays(1)
        val start = day.atTime(15, 0)
        val address = "desk@lab.example"
        val zone = ZoneId.systemDefault()
        var saved: EventDraft? = null
        compose.setContent {
            EventEditor(EventDraft(start, subject = "Plan"), null, cal, listOf(account), listOf(cal), {}, emptyList(),
                true, false, null, {}, { key, addresses, date ->
                    assertEquals(cal.accountKey, key)
                    assertEquals(listOf(address), addresses)
                    assertEquals(day, date)
                    listOf(PersonSchedule(account.upn!!, emptyList()), PersonSchedule(address, listOf(
                        BusyBlock(day.atTime(7, 0).atZone(zone).toInstant(), day.atTime(10, 30).atZone(zone).toInstant(), "busy"))))
                }) { saved = it }
        }
        compose.onNodeWithText("Add attendees").performScrollTo().performTextInput(address)
        compose.onNodeWithText("Add attendee").performScrollTo().performClick()
        compose.onNodeWithText("Show free/busy").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasText("Use this slot"), 5000)
        compose.onNodeWithText("Use this slot").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        assertEquals(day.atTime(10, 30), saved?.start)
        assertEquals(day.atTime(11, 30), saved?.end)
    }

    @Test fun holdingEmptySlotPrefillsHalfHour() {
        val day = LocalDate.of(2026, 5, 12)
        var start by androidx.compose.runtime.mutableStateOf<LocalDateTime?>(null)
        compose.setContent {
            val value = start
            if (value == null) TimeGrid(emptyList(), day, 1, day.atStartOfDay(ZoneOffset.UTC), {}, { start = it })
            else EventEditor(EventDraft(value), null, cal, listOf(account), listOf(cal), {}, emptyList(), true, false, null, {}, { _, _, _ -> emptyList() }, {})
        }
        compose.onNodeWithTag("slots-$day").performTouchInput {
            // Coordinates are relative to the day column, whose visible bounds are clipped by scrolling.
            longClick(androidx.compose.ui.geometry.Offset(centerX, 40f))
        }
        compose.onNodeWithText("07:30").assertExists()
        compose.onNodeWithText("08:30").assertExists()
    }
}
