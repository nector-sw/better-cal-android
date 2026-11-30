package at.sw.bettercalendarm365.data

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class EventDraftTest {
    @Test fun autocompleteMergesSavedPeopleAndCachedAttendees() {
        val saved = personCalendar("a", Contact("desk@lab.example", "Büro"))
        val cached = listOf(Contact("DESK@lab.example", "Desk"), Contact("guest@lab.example", "Guest"))
        val contacts = attendeeContacts(listOf(saved, saved.copy(id = "primary", isPerson = false)), cached)
        assertEquals("Desk", attendeeContacts(listOf(saved.copy(name = saved.personAddress)), cached).first().name)
        for ((query, expected) in listOf("buro lab" to listOf("desk@lab.example"), "guest" to listOf("guest@lab.example"),
            "lab" to listOf("desk@lab.example", "guest@lab.example"), "absent" to emptyList())) {
            assertEquals(query, expected, suggestions(contacts, query).map { it.address })
        }
    }

    private val zone = ZoneId.of("Europe/Vienna")
    private val account = Account("a", "Lab", "", "lab.example", upn = "owner@lab.example")
    private val time = LocalDateTime.parse("2026-05-12T10:30")
    private val person = Attendee("Büro", "plan@lab.example", "optional", "")
    private val event = Event("a", "c", "e", time.atZone(zone).toInstant().toEpochMilli(),
        time.plusHours(1).atZone(zone).toInstant().toEpochMilli(), subject = "Plan", reminder = 15,
        attendees = Json.encodeToString(listOf(person)))
    private val draft = EventDraft.from(event, zone)

    @Test fun privateChangesNeverNotifyAndReceivedMeetingsOnlyWritePrivateChanges() {
        val edited = draft.copy(reminder = 30, categories = listOf("Work"), sensitivity = "private", showAs = "free")
        for (organizer in listOf(true, false)) {
            val original = event.copy(isOrganizer = organizer)
            val change = if (organizer) edited else edited.copy(subject = "Changed", people = emptyList(),
                start = time.plusDays(2), location = "Changed", body = "Changed")
            val write = change.write(zone, account, original) { null }
            assertEquals(setOf("categories", "sensitivity", "showAs", "isReminderOn", "reminderMinutesBeforeStart"), write.body!!.keys)
            assertTrue(write.recipients.isEmpty())
        }
    }

    @Test fun patchFieldGroups() {
        val cases = listOf(
            draft to emptySet(), draft.copy(subject = "Update") to setOf("subject"),
            draft.copy(body = "Text") to setOf("body"), draft.copy(teams = true) to emptySet(),
            draft.copy(location = "Lab") to setOf("location"), draft.copy(categories = listOf("Lab")) to setOf("categories"),
            draft.copy(people = emptyList()) to setOf("attendees"), draft.copy(showAs = "free") to setOf("showAs"),
            draft.copy(sensitivity = "private") to setOf("sensitivity"), draft.copy(reminder = null) to setOf("isReminderOn"),
            draft.copy(reminder = 120) to setOf("isReminderOn", "reminderMinutesBeforeStart"),
            draft.moveStart(time.plusDays(1)) to setOf("start", "end", "isAllDay"),
            draft.copy(allDay = true, end = time.plusDays(1)) to setOf("start", "end", "isAllDay"))
        for ((change, expected) in cases) assertEquals(expected, change.write(zone, account, event) { null }.body!!.keys)
        val changed = draft.moveStart(time.plusHours(2)).write(zone, account, event) { null }.body!!
        assertEquals("Europe/Vienna", changed["start"]!!.jsonObject["timeZone"]!!.jsonPrimitive.content)
        assertEquals("2026-05-12T13:30:00", changed["end"]!!.jsonObject["dateTime"]!!.jsonPrimitive.content)
        val day = draft.copy(allDay = true, end = time.plusDays(1)).write(zone, account, event) { null }.body!!
        assertEquals("2026-05-12T00:00:00", day["start"]!!.jsonObject["dateTime"]!!.jsonPrimitive.content)
        assertEquals("2026-05-13T00:00:00", day["end"]!!.jsonObject["dateTime"]!!.jsonPrimitive.content)
        assertNull(draft.copy(body = "Edit").write(zone, account, event.copy(isOnlineMeeting = true)).body!!["body"])
    }

    @Test fun skippedHourNormalizesOnceAndIsInvalidForARecurringStart() {
        val start = LocalDateTime.parse("2026-03-29T02:15")
        val single = EventDraft(start, end = start.plusHours(2), subject = "Plan", teams = false)
        assertEquals("2026-03-29T03:15:00", single.write(zone, account) { null }.body!!["start"]!!.jsonObject["dateTime"]!!.jsonPrimitive.content)
        assertFalse(single.copy(repeat = RepeatRule("weekly")).validTimes(zone))
    }

    @Test fun retryAfterAmbiguousPatchSkipsAnAlreadyAppliedChange() {
        val updated = draft.copy(location = "Lab")
        val retry = updated.write(zone, account, event, event.copy(location = "Lab"))
        assertTrue(retry.body!!.isEmpty())
        assertTrue(retry.recipients.isEmpty())
    }

    @Test fun confirmationsAndConcurrentAttendeeChanges() {
        val added = person.copy(address = "new@lab.example", type = "required")
        val elsewhere = person.copy(address = "room@lab.example", type = "resource")
        val latest = event.copy(attendees = Json.encodeToString(listOf(person, elsewhere)))
        val edit = draft.copy(people = listOf(person, added))
        val adding = edit.write(zone, account, event, latest) { null }
        assertEquals(listOf(added.address), adding.recipients)
        assertEquals(listOf("optional", "resource", "required"), adding.body!!["attendees"]!!.jsonArray.map {
            it.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals(setOf(person.address, added.address, elsewhere.address),
            edit.copy(subject = "Change").write(zone, account, event, latest) { null }.recipients.toSet())
        assertEquals(listOf(person.address), draft.copy(people = emptyList()).write(zone, account, event) { null }.recipients)
        assertTrue(draft.write(zone, account, event) { null }.recipients.isEmpty())
        assertEquals(listOf(person.address), deleteWrite(event).recipients)
        assertTrue(deleteWrite(event.copy(attendees = "[]")).recipients.isEmpty())
        assertTrue(replyWrite(event, Reply.Accept, "skip", false).recipients.isEmpty())
        assertEquals(listOf("org@lab.example"), replyWrite(event.copy(organizerAddress = "org@lab.example"), Reply.Accept, "", true).recipients)
        assertTrue(draft.copy(people = emptyList(), teams = false).write(zone, account) { null }.recipients.isEmpty())
    }

    @Test fun creationIncludesTeamsOrganizerAndRecurrence() {
        val write = draft.copy(teams = true, repeat = RepeatRule("weekly", 2, "numbered", 5)).write(zone, account) { null }
        assertEquals(setOf(account.upn, person.address), write.recipients.toSet())
        val body = write.body!!
        assertEquals("teamsForBusiness", body["onlineMeetingProvider"]!!.jsonPrimitive.content)
        assertTrue(body["isOnlineMeeting"]!!.jsonPrimitive.boolean)
        assertEquals(draft.transactionId, body["transactionId"]!!.jsonPrimitive.content)
        val recurrence = body["recurrence"]!!.jsonObject
        assertEquals("""["tuesday"]""", recurrence["pattern"]!!.jsonObject["daysOfWeek"].toString())
        assertEquals(5, recurrence["range"]!!.jsonObject["numberOfOccurrences"]!!.jsonPrimitive.int)
    }

    @Test fun suggestionsCountEventsAndMatchSearchNormalization() {
        val rows = listOf(EventContacts("Straße", "west@lab.example", event.attendees),
            EventContacts("Büro", person.address.uppercase(), event.attendees))
        assertEquals(listOf(person.address, "west@lab.example"), suggestions(rankedContacts(rows), "lab").map { it.address })
        assertEquals(person.address, suggestions(rankedContacts(rows), "buro").single().address)
        assertEquals("west@lab.example", suggestions(rankedContacts(rows), "strasse").single().address)
    }

    @Test fun availabilityAndReadOnlyPersonCalendarsHaveNoWriteActions() {
        val cal = CalendarRow("a", "c", "Team", null, true, true, true)
        val invite = event.copy(isOrganizer = false, organizerAddress = "host@lab.example")
        assertTrue(invite.answerable(cal, account))
        assertFalse(invite.copy(isFreeBusy = true).answerable(cal, account))
        assertFalse(event.copy(isFreeBusy = true).editable(cal))
        val person = cal.copy(isPerson = true, canEdit = false)
        assertFalse(event.editable(person))
        assertFalse(invite.answerable(person, account))
    }

    @Test fun seriesScopeAndPermissions() {
        val instance = event.copy(seriesMasterId = "master", organizerAddress = "org@lab.example", isOrganizer = false)
        assertEquals("e", instance.targetId(false))
        assertEquals("master", instance.targetId(true))
        val calendar = CalendarRow("a", "c", "Team", null, true, true, true)
        assertTrue(instance.editable(calendar))
        assertTrue(instance.editable(calendar.copy(isDefault = false)))
        assertFalse(instance.editable(calendar.copy(hasExternalOwner = true)))
        assertTrue(instance.copy(isCancelled = true).removableCancellation(calendar.copy(isDefault = false)))
        assertFalse(instance.copy(isCancelled = true).removableCancellation(calendar.copy(canEdit = false)))
        assertTrue(instance.answerable(calendar, account))
        assertFalse(instance.answerable(calendar.copy(isDefault = false, ownerAddress = "shared@lab.example"), account))
        assertTrue(instance.copy(isOrganizer = true).editable(calendar))
        assertFalse(instance.copy(isOrganizer = true).editable(calendar.copy(canEdit = false)))
    }
}
