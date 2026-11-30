package at.sw.bettercalendarm365.reminders

import at.sw.bettercalendarm365.data.Event
import java.time.Duration
import java.time.ZoneId
import java.util.Base64

internal const val MINUTE = 60_000L
internal val HORIZON = Duration.ofHours(48).toMillis()
internal val GRACE = Duration.ofMinutes(15).toMillis()

// Graph supplies a distinct event ID for each calendarView occurrence, including exceptions.
internal fun Event.occurrenceKey(): String {
    val encoder = Base64.getUrlEncoder().withoutPadding()
    return listOf(accountId, calendarId, eventId)
        .joinToString(".") { encoder.encodeToString(it.toByteArray(Charsets.UTF_8)) }
}

internal data class Reminder(val occurrence: String, val offset: Int, val due: Long, val end: Long,
    val iCalUId: String? = null) {
    val key = "${iCalUId?.let { "uid:$it" } ?: occurrence}:$offset:$due"
}

internal fun Event.reminder(zone: ZoneId): Reminder? {
    val offset = reminder ?: return null
    if (isCancelled || isFreeBusy || responseStatus == "declined" || offset < 0) return null
    val due = start(zone).toInstant().toEpochMilli() - offset * MINUTE
    return Reminder(occurrenceKey(), offset, due, end(zone).toInstant().toEpochMilli(), iCalUId)
}

internal data class ReminderPlan(val nextDeadline: Long?, val deliver: List<Reminder>)

internal fun planReminders(reminders: Collection<Reminder>, now: Long, fired: Set<String>,
    snoozes: Map<String, Long>): ReminderPlan {
    var next: Long? = null
    val deliver = mutableListOf<Reminder>()
    for (reminder in reminders.distinctBy { it.key }) {
        val due = snoozes[reminder.key] ?: if (reminder.key in fired) continue else reminder.due
        val pointAtStart = reminder.offset == 0 && reminder.due == reminder.end
        if (due !in (now - GRACE)..(now + HORIZON) || due > reminder.end) continue
        if (reminder.end <= now && !pointAtStart) continue
        if (due <= now) deliver += reminder else next = minOf(next ?: due, due)
    }
    return ReminderPlan(next, deliver)
}
