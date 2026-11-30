package at.sw.bettercalendarm365.data

import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.serialization.json.*

data class RepeatRule(val pattern: String = "none", val interval: Int = 1, val range: String = "noEnd",
    val count: Int = 10, val until: LocalDate? = null) : java.io.Serializable {
    fun json(start: LocalDate, graphZone: String) = buildJsonObject {
        putJsonObject("pattern") {
            put("type", pattern)
            put("interval", interval)
            if (pattern == "weekly") {
                putJsonArray("daysOfWeek") { add(start.dayOfWeek.name.lowercase()) }
                put("firstDayOfWeek", "monday")
            }
            if (pattern in listOf("absoluteMonthly", "absoluteYearly")) put("dayOfMonth", start.dayOfMonth)
            if (pattern == "absoluteYearly") put("month", start.monthValue)
        }
        putJsonObject("range") {
            put("type", range)
            put("startDate", start.toString())
            put("recurrenceTimeZone", graphZone)
            if (range == "numbered") put("numberOfOccurrences", count)
            if (range == "endDate") put("endDate", (until ?: start.plusDays(90)).toString())
        }
    }
}

data class EventDraft(val start: LocalDateTime, val end: LocalDateTime = start.plusHours(1),
    val subject: String = "", val allDay: Boolean = false, val location: String = "", val body: String = "",
    val people: List<Attendee> = emptyList(), val teams: Boolean = true, val showAs: String = "busy",
    val reminder: Int? = 15, val sensitivity: String = "normal", val categories: List<String> = emptyList(),
    val repeat: RepeatRule = RepeatRule(), val transactionId: String = UUID.randomUUID().toString()) : java.io.Serializable {
    fun validTimes(zone: ZoneId): Boolean {
        if (allDay) return end.toLocalDate() > start.toLocalDate()
        if (repeat.pattern != "none" && (zone.rules.getValidOffsets(start).isEmpty() || zone.rules.getValidOffsets(end).isEmpty())) return false
        return end.atZone(zone).toInstant() > start.atZone(zone).toInstant()
    }

    fun moveStart(time: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): EventDraft {
        val nextEnd = if (allDay) time.plus(Duration.between(start, end))
            else time.atZone(zone).plus(Duration.between(start.atZone(zone), end.atZone(zone))).toLocalDateTime()
        return copy(start = time, end = nextEnd)
    }

    companion object {
        fun from(event: Event, zone: ZoneId) = EventDraft(event.start(zone).toLocalDateTime(), event.end(zone).toLocalDateTime(),
            event.subject, event.isAllDay, event.location, event.bodyText, event.people(), event.isOnlineMeeting || event.joinUrl != null,
            event.showAs.ifBlank { "busy" }, event.reminder, event.sensitivity.ifBlank { "normal" }, Json.decodeFromString(event.categories))
    }
}

fun EventDraft.afterRecovery(event: Event, account: Account): EventDraft {
    val self = event.people().filter { attendee ->
        listOfNotNull(account.mail, account.upn).any { it.equals(attendee.address, true) }
    }
    return copy(teams = event.isOnlineMeeting, repeat = RepeatRule(), people = (people + self).distinctBy { it.key() })
}

fun Event.people(): List<Attendee> = Json.decodeFromString(attendees)
fun Event.organized() = isOrganizer ?: (responseStatus == "organizer" || organizerAddress.isBlank())
fun Event.editable(calendar: CalendarRow) = !isFreeBusy && calendar.canEdit && !isCancelled &&
    (organized() || (!calendar.isPerson && !calendar.hasExternalOwner))
fun Event.answerable(calendar: CalendarRow, account: Account) = !isCancelled && !isFreeBusy && (!calendar.isPerson || calendar.canEdit) && !organized() &&
    (if (calendar.ownerAddress.isNullOrBlank()) calendar.isDefault
     else listOfNotNull(account.upn, account.mail).any { it.equals(calendar.ownerAddress, true) })
fun Event.removableCancellation(calendar: CalendarRow) = isCancelled && !isFreeBusy && calendar.canEdit && !organized()

internal val personalFields = setOf("isReminderOn", "reminderMinutesBeforeStart", "categories", "showAs", "sensitivity")

fun Event.targetId(series: Boolean) = if (series && type != "seriesMaster") requireNotNull(seriesMasterId) else eventId
fun Event.seriesChoice() = seriesMasterId != null || type in listOf("occurrence", "exception")

fun Event.bodyLocked() = isOnlineMeeting || joinUrl != null || hasMeetingLink || containsMeetingLink(bodyText)

private val meetingLink = Regex("""https?://(?:[\w-]+\.)*teams\.(?:microsoft\.com|cloud\.microsoft|live\.com)/(?:l/meetup-join/|meet/)""", RegexOption.IGNORE_CASE)
private val encodedAscii = Regex("%([0-7][0-9a-fA-F])")

internal fun containsMeetingLink(content: String): Boolean {
    var text = content.replace("&#x2F;", "/", true).replace("&#47;", "/")
        .replace("&#x2E;", ".", true).replace("&#46;", ".")
    repeat(3) {
        if (meetingLink.containsMatchIn(text)) return true
        if ('%' !in text) return false
        text = encodedAscii.replace(text) { it.groupValues[1].toInt(16).toChar().toString() }
    }
    return meetingLink.containsMatchIn(text)
}

internal fun attendeeContacts(calendars: List<CalendarRow>, cached: List<Contact>): List<Contact> {
    val cachedByAddress = cached.associateBy { canonicalAddress(it.address) }
    val saved = calendars.filter { it.isPerson }.map { person ->
        val address = canonicalAddress(person.personAddress)
        val name = person.name.takeUnless { it.isBlank() || it.equals(address, true) }
        Contact(address, name ?: cachedByAddress[address]?.name.orEmpty())
    }
    return (saved + cached).distinctBy { canonicalAddress(it.address) }
}

fun suggestions(contacts: List<Contact>, query: String): List<Contact> {
    val tokens = EventSearch.normalize(query.trim()).split(Regex("\\s+"))
    return contacts.asSequence().filter { contact -> tokens.all { it in contact.searchText } }.take(10).toList()
}

private fun Attendee.key() = address.trim().lowercase()
private fun peopleJson(people: List<Attendee>) = buildJsonArray {
    for (p in people) addJsonObject {
        put("type", p.type.ifBlank { "required" })
        putJsonObject("emailAddress") {
            put("address", p.address)
            if (p.name.isNotBlank()) put("name", p.name)
        }
    }
}

enum class Reply(val action: String, val status: String) {
    Accept("accept", "accepted"), Tentative("tentativelyAccept", "tentativelyAccepted"), Decline("decline", "declined")
}

data class EventWrite(val method: String, val id: String?, val body: JsonObject?, val recipients: List<String>,
    val reply: Reply? = null, val subject: String = "", val changeKey: String? = null,
    val series: Boolean = false, val sender: String? = null, val calendarName: String? = null,
    val creationWindow: ClosedRange<Instant>? = null)

fun deleteWrite(event: Event) = EventWrite("DELETE", event.eventId, null,
    if (event.organized()) event.people().map { it.address }.distinct() else emptyList(),
    subject = event.subject, changeKey = event.changeKey)
fun replyWrite(event: Event, response: Reply, comment: String, send: Boolean) = EventWrite("POST", event.eventId,
    buildJsonObject {
        put("sendResponse", send)
        if (send && comment.isNotBlank()) put("comment", comment)
    }, if (send) listOf(event.organizerAddress) else emptyList(), response, event.subject)

fun EventDraft.write(zone: ZoneId, account: Account, original: Event? = null, latest: Event? = original,
    windowsId: (String) -> String? = android.icu.util.TimeZone::getWindowsID): EventWrite {
    val zoneId = if (zone == ZoneOffset.UTC) "UTC" else zone.id
    val personalOnly = original?.organized() == false || latest?.organized() == false
    val before = original?.let { EventDraft.from(it, zone) }
    val current = latest?.people().orEmpty()
    val timeStart = if (allDay) start.toLocalDate().atStartOfDay() else start
    val timeEnd = if (allDay) end.toLocalDate().atStartOfDay() else end
    require(personalOnly || (subject.isNotBlank() && validTimes(zone)))
    val next = people.distinctBy { it.key() }.toMutableList()
    val organizer = account.mail?.takeIf(String::isNotBlank) ?: account.upn
    if (before == null && teams && !organizer.isNullOrBlank() && next.none { it.address.equals(organizer, true) })
        next.add(Attendee(account.displayName.orEmpty(), organizer, "required", ""))
    val previousKeys = before?.people.orEmpty().map { it.key() }.toSet()
    val nextKeys = next.map { it.key() }.toSet()
    val merged = if (before == null) next else
        (current.filter { it.key() !in previousKeys - nextKeys } + next.filter { it.key() !in previousKeys }).distinctBy { it.key() }
    val live = latest?.let { EventDraft.from(it, zone) }
    // Checking against the live value as well as the opening snapshot also
    // makes a user-initiated retry of an already-applied PATCH a no-op.
    fun <T> changed(field: EventDraft.() -> T) = before == null || (field() != before.field() && (live == null || field() != live.field()))
    fun EventDraft.times() = Triple(start, end, allDay)
    val graphZone by lazy { windowsId(zoneId) ?: zoneId }
    val patch = buildJsonObject {
        if (changed { showAs }) put("showAs", showAs)
        if (changed { sensitivity }) put("sensitivity", sensitivity)
        if (changed { categories }) put("categories", Json.encodeToJsonElement(categories))
        if (changed { reminder }) {
            put("isReminderOn", reminder != null)
            reminder?.let { put("reminderMinutesBeforeStart", it) }
        }
        if (personalOnly) return@buildJsonObject
        if (changed { subject.trim() }) put("subject", subject.trim())
        if (changed { times() }) {
            for ((key, time) in listOf("start" to timeStart, "end" to timeEnd)) putJsonObject(key) {
                val local = if (allDay) time else time.atZone(zone).toLocalDateTime()
                put("dateTime", local.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                put("timeZone", graphZone)
            }
            put("isAllDay", allDay)
        }
        if (changed { location }) putJsonObject("location") { put("displayName", location) }
        if (changed { body } && latest?.bodyLocked() != true) putJsonObject("body") { put("contentType", "text"); put("content", body) }
        if (before == null || (previousKeys != nextKeys && merged != current)) put("attendees", peopleJson(merged))
        if (before == null) {
            put("transactionId", transactionId)
            put("allowNewTimeProposals", true)
            if (teams) { put("isOnlineMeeting", true); put("onlineMeetingProvider", "teamsForBusiness") }
            if (repeat.pattern != "none") put("recurrence", repeat.json(start.toLocalDate(), graphZone))
        }
    }
    val existing = current.map { it.key() }.toSet()
    val after = merged.map { it.key() }.toSet()
    val recipients = when {
        before != null && patch.keys.all { it in personalFields } -> emptySet()
        patch.keys == setOf("attendees") && after.containsAll(existing) -> after - existing
        else -> after + existing
    }
    return EventWrite(if (before == null) "POST" else "PATCH", original?.eventId, patch, recipients.toList(),
        subject = patch["subject"]?.jsonPrimitive?.content ?: latest?.subject.orEmpty(), changeKey = latest?.changeKey,
        creationWindow = if (before == null)
            timeStart.atZone(zone).minusDays(1).toInstant()..timeEnd.atZone(zone).plusDays(1).toInstant() else null)
}
