package at.sw.bettercalendarm365.graph

import at.sw.bettercalendarm365.data.*
import java.io.IOException
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.*

internal class FreeBusyUnavailable : IOException()

// Exchange can return numeric or named free/busy response codes.
private val unavailableSharingCodes = setOf("ErrorAccessDenied", "AccessDenied",
    "ErrorNoFreeBusyAccess", "5037", "ErrorMailRecipientNotFound", "5009")

internal fun scheduleRequest(addresses: List<String>, from: Instant, until: Instant): String {
    fun utc(time: Instant) = buildJsonObject {
        put("dateTime", DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(time.atOffset(ZoneOffset.UTC)))
        put("timeZone", "UTC")
    }
    return buildJsonObject {
        put("schedules", JsonArray(addresses.map(::JsonPrimitive)))
        put("startTime", utc(from))
        put("endTime", utc(until))
        put("availabilityViewInterval", 30)
    }.toString()
}

internal fun parseSchedules(raw: String, addresses: List<String>, from: Instant, until: Instant,
    requireAvailability: Boolean = false): List<PersonSchedule> {
    val schedules = Json.parseToJsonElement(raw).jsonObject.getValue("value").jsonArray.associate {
        val obj = it.jsonObject
        canonicalAddress(obj.getValue("scheduleId").jsonPrimitive.content) to obj
    }
    return addresses.map { address ->
        val schedule = schedules[canonicalAddress(address)]
        val error = schedule?.get("error")
        if (error != null && error != JsonNull) {
            val code = (error as? JsonObject)?.get("responseCode") as? JsonPrimitive
            if (requireAvailability && code?.contentOrNull !in unavailableSharingCodes) {
                throw IOException("getSchedule returned a recipient error")
            }
            return@map PersonSchedule(address, null)
        }
        val items = schedule?.get("scheduleItems") as? JsonArray
        val view = (schedule?.get("availabilityView") as? JsonPrimitive)?.contentOrNull
        val blocks = if (items.isNullOrEmpty() && !view.isNullOrEmpty()) availabilityBlocks(view, from, until)
        else if (requireAvailability && items.isNullOrEmpty()) null
        else items?.mapNotNull {
            val item = it.jsonObject
            val status = item["status"]?.jsonPrimitive?.content ?: "busy"
            if (status == "free") null else BusyBlock(eventInstant(item.getValue("start").jsonObject),
                eventInstant(item.getValue("end").jsonObject), status)
        }
        if (requireAvailability && !view.isNullOrEmpty() && blocks == null) throw IOException("Invalid availabilityView")
        PersonSchedule(address, blocks)
    }
}

// A recipient may expose just the interval string. An incomplete day cannot establish a common slot.
private fun availabilityBlocks(view: String, from: Instant, until: Instant): List<BusyBlock>? {
    val interval = 30 * 60L
    if (view.length.toLong() != (Duration.between(from, until).seconds + interval - 1) / interval) return null
    val statuses = listOf("free", "tentative", "busy", "oof", "workingElsewhere")
    val blocks = mutableListOf<BusyBlock>()
    var i = 0
    while (i < view.length) {
        val start = i
        val code = view[i]
        val status = statuses.getOrNull(code - '0') ?: return null
        while (i < view.length && view[i] == code) i++
        if (status != "free") blocks += BusyBlock(from.plusSeconds(start * interval), minOf(from.plusSeconds(i * interval), until), status)
    }
    return blocks
}

internal suspend fun scheduleEvents(calendar: CalendarRow, window: DateWindow, label: (String) -> String,
    fetch: suspend (Instant, Instant) -> List<BusyBlock>): List<Event> {
    val rows = linkedMapOf<String, Event>()
    var from = window.start
    while (from < window.end) {
        val until = minOf(window.end, from.plus(Duration.ofDays(42)))
        for (block in fetch(from, until)) {
            val id = "fb:${block.start}:${block.end}:${block.status}"
            val start = block.start.atZone(window.zone)
            val end = block.end.atZone(window.zone)
            val allDay = start.toLocalTime() == LocalTime.MIDNIGHT && end.toLocalTime() == LocalTime.MIDNIGHT && end > start
            rows[id] = Event(calendar.accountKey, calendar.id, id, block.start.toEpochMilli(), block.end.toEpochMilli(),
                subject = label(block.status), showAs = block.status, isFreeBusy = true, isAllDay = allDay,
                allDayStartDate = start.toLocalDate().toString().takeIf { allDay },
                allDayEndDate = end.toLocalDate().toString().takeIf { allDay })
        }
        from = until
    }
    return rows.values.toList()
}
