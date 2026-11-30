package at.sw.bettercalendarm365.data

import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.serialization.json.*

data class RepeatRule(val pattern: String = "none", val interval: Int = 1, val range: String = "noEnd",
    val count: Int = 10, val until: LocalDate? = null) : java.io.Serializable {
    fun json(start: LocalDate, zone: ZoneId) = buildJsonObject {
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
            put("recurrenceTimeZone", zone.id)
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

fun Event.people(): List<Attendee> = Json.decodeFromString(attendees)
fun Event.organized() = isOrganizer ?: (responseStatus == "organizer" || organizerAddress.isBlank())
fun Event.editable(calendar: CalendarRow) = calendar.canEdit && !isCancelled && (organized() || organizerAddress.isBlank())
fun Event.answerable(calendar: CalendarRow, account: Account) = !organized() && !isCancelled &&
    (if (calendar.ownerAddress.isNullOrBlank()) calendar.isDefault
     else listOfNotNull(account.upn, account.mail).any { it.equals(calendar.ownerAddress, true) })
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

data class ContactSuggestion(val person: Attendee, val searchText: String)

fun rankedContacts(rows: List<EventContacts>): List<ContactSuggestion> {
    val candidates = rows.flatMap { row ->
        (listOf(Attendee(row.organizerName, row.organizerAddress, "required", "")) +
            Json.decodeFromString<List<Attendee>>(row.attendees)).filter { it.address.isNotBlank() }.distinctBy { it.address.lowercase() }
    }
    return candidates.groupBy { it.address.lowercase() }.values.sortedWith(compareByDescending<List<Attendee>> { it.size }
        .thenBy { it.first().address.lowercase() }).map { group ->
            val person = group.firstOrNull { it.name.isNotBlank() } ?: group.first()
            ContactSuggestion(person, EventSearch.normalize(person.name + " " + person.address))
        }
}

fun suggestions(contacts: List<ContactSuggestion>, query: String): List<Attendee> {
    val tokens = EventSearch.normalize(query.trim()).split(Regex("\\s+"))
    return contacts.asSequence().filter { contact -> tokens.all { it in contact.searchText } }.take(10).map { it.person }.toList()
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
    val series: Boolean = false, val sender: String? = null, val calendarName: String? = null)

fun deleteWrite(event: Event) = EventWrite("DELETE", event.eventId, null, event.people().map { it.address }.distinct(),
    subject = event.subject, changeKey = event.changeKey)
fun replyWrite(event: Event, response: Reply, comment: String, send: Boolean) = EventWrite("POST", event.eventId,
    buildJsonObject {
        put("sendResponse", send)
        if (send && comment.isNotBlank()) put("comment", comment)
    }, if (send) listOf(event.organizerAddress) else emptyList(), response, event.subject)

fun EventDraft.write(zone: ZoneId, account: Account, original: Event? = null, latest: Event? = original): EventWrite {
    val graphZone = if (zone.normalized() == ZoneOffset.UTC) ZoneId.of("UTC") else zone
    val before = original?.let { EventDraft.from(it, zone) }
    val current = latest?.people().orEmpty()
    val timeStart = if (allDay) start.toLocalDate().atStartOfDay() else start
    val timeEnd = if (allDay) end.toLocalDate().atStartOfDay() else end
    require(subject.isNotBlank() && validTimes(zone))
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
    val patch = buildJsonObject {
        if (changed { subject.trim() }) put("subject", subject.trim())
        if (changed { times() }) {
            for ((key, time) in listOf("start" to timeStart, "end" to timeEnd)) putJsonObject(key) {
                val local = if (allDay) time else time.atZone(zone).toLocalDateTime()
                put("dateTime", local.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                put("timeZone", graphZone.id)
            }
            put("isAllDay", allDay)
        }
        if (changed { location }) putJsonObject("location") { put("displayName", location) }
        if (changed { body } && latest?.bodyLocked() != true) putJsonObject("body") { put("contentType", "text"); put("content", body) }
        if (changed { showAs }) put("showAs", showAs)
        if (changed { sensitivity }) put("sensitivity", sensitivity)
        if (changed { categories }) put("categories", Json.encodeToJsonElement(categories))
        if (changed { reminder }) {
            put("isReminderOn", reminder != null)
            reminder?.let { put("reminderMinutesBeforeStart", it) }
        }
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
        patch.isEmpty() -> emptySet()
        patch.keys == setOf("attendees") && after.containsAll(existing) -> after - existing
        else -> after + existing
    }
    return EventWrite(if (before == null) "POST" else "PATCH", original?.eventId, patch, recipients.toList(),
        subject = patch["subject"]?.jsonPrimitive?.content ?: latest?.subject.orEmpty(), changeKey = latest?.changeKey)
}
