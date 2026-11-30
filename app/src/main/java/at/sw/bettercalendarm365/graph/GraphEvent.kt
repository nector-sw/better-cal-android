package at.sw.bettercalendarm365.graph

import android.icu.util.TimeZone
import android.text.Html
import at.sw.bettercalendarm365.data.*
import java.time.*
import java.util.Base64
import kotlinx.serialization.json.*

internal const val EVENT_FIELDS = "id,iCalUId,seriesMasterId,type,subject,start,end,isAllDay,originalStartTimeZone," +
    "originalEndTimeZone,location,organizer,attendees,responseStatus,showAs,sensitivity,isCancelled," +
    "isOrganizer,isReminderOn,reminderMinutesBeforeStart,recurrence,isOnlineMeeting,onlineMeeting,onlineMeetingUrl,webLink,categories,body,lastModifiedDateTime,changeKey"

internal fun decodeClaims(header: List<String>): String? {
    val encoded = header.firstNotNullOfOrNull {
        Regex("""(?:^|[,\s])claims\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
    } ?: return null
    return runCatching {
        val bytes = Base64.getDecoder().decode(encoded.replace('-', '+').replace('_', '/'))
        String(bytes, Charsets.UTF_8).also { Json.parseToJsonElement(it).jsonObject }
    }.getOrNull()
}

private fun JsonObject?.str(key: String) = this?.get(key)?.jsonPrimitive?.contentOrNull
private fun JsonObject?.obj(key: String) = this?.get(key) as? JsonObject

internal fun eventInstant(date: JsonObject): Instant {
    val raw = date.getValue("dateTime").jsonPrimitive.content
    return runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrElse {
        LocalDateTime.parse(raw).atZone(zone(date.str("timeZone"))).toInstant()
    }
}

private fun zone(name: String?): ZoneId {
    if (name.isNullOrEmpty() || name == "UTC") return ZoneOffset.UTC
    return runCatching { ZoneId.of(name) }.getOrElse {
        ZoneId.of(TimeZone.getIDForWindowsID(name, "001") ?: "UTC")
    }
}

private fun floatingDate(date: JsonObject, instant: Instant, original: String?): String {
    val wall = LocalDateTime.parse(date.getValue("dateTime").jsonPrimitive.content,
        java.time.format.DateTimeFormatter.ISO_DATE_TIME)
    // Graph may return either a floating midnight or the UTC instant of the original midnight.
    return if (wall.toLocalTime() == LocalTime.MIDNIGHT) wall.toLocalDate().toString()
        else instant.atZone(zone(original)).toLocalDate().toString()
}

internal fun JsonObject.toEvent(accountId: String, calendarId: String, fullBody: Boolean = false): Event {
    val start = getValue("start").jsonObject
    val end = getValue("end").jsonObject
    val from = eventInstant(start)
    val to = eventInstant(end)
    val allDay = str("isAllDay").toBoolean()
    val organizer = obj("organizer").obj("emailAddress")
    val people = (get("attendees") as? JsonArray).orEmpty().map {
        val person = it.jsonObject
        val email = person.obj("emailAddress")
        Attendee(email.str("name").orEmpty(), email.str("address").orEmpty(), person.str("type").orEmpty(),
            person.obj("status").str("response").orEmpty())
    }
    val tags = (get("categories") as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
    val subject = str("subject").orEmpty()
    val location = obj("location").str("displayName").orEmpty()
    val name = organizer.str("name").orEmpty()
    val address = organizer.str("address").orEmpty()
    val graphBody = obj("body")
    val content = graphBody.str("content").orEmpty()
    val plain = if (graphBody.str("contentType").equals("html", ignoreCase = true))
        Html.fromHtml(content, Html.FROM_HTML_MODE_COMPACT).toString().trimEnd() else content
    val body = if (fullBody) plain else plain.take(20_000)
    val fields = listOf(subject, location, name, address) + tags + people.flatMap { listOf(it.name, it.address) }
    return Event(
        accountId = accountId, calendarId = calendarId, eventId = getValue("id").jsonPrimitive.content,
        startUtcMillis = from.toEpochMilli(), endUtcMillis = to.toEpochMilli(),
        iCalUId = str("iCalUId")?.takeIf(String::isNotBlank), seriesMasterId = str("seriesMasterId"), type = str("type"), subject = subject,
        isAllDay = allDay, isOrganizer = str("isOrganizer")?.toBoolean(),
        reminder = if (str("isReminderOn").toBoolean()) str("reminderMinutesBeforeStart")?.toIntOrNull() ?: 15 else null,
        recurrence = obj("recurrence")?.toString(),
        allDayStartDate = if (allDay) floatingDate(start, from, str("originalStartTimeZone")) else null,
        allDayEndDate = if (allDay) floatingDate(end, to, str("originalEndTimeZone") ?: str("originalStartTimeZone")) else null,
        location = location, organizerName = name, organizerAddress = address, attendees = Json.encodeToString(people),
        responseStatus = obj("responseStatus").str("response").orEmpty(), showAs = str("showAs").orEmpty(),
        sensitivity = str("sensitivity").orEmpty(), isCancelled = str("isCancelled").toBoolean(),
        isOnlineMeeting = str("isOnlineMeeting").toBoolean(), hasMeetingLink = containsMeetingLink(content),
        joinUrl = obj("onlineMeeting").str("joinUrl")?.takeIf(String::isNotBlank) ?: str("onlineMeetingUrl"),
        webLink = str("webLink"), categories = Json.encodeToString(tags), bodyText = body,
        lastModified = str("lastModifiedDateTime"), changeKey = str("changeKey"),
        searchText = EventSearch.normalize(fields.joinToString("\n")), bodySearchText = EventSearch.normalize(body),
    )
}
