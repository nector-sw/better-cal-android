package at.sw.bettercalendarm365.reminders

import at.sw.bettercalendarm365.data.Event
import java.time.Duration
import java.time.ZoneId
import java.util.Base64

internal const val MINUTE = 60_000L
internal val HORIZON = Duration.ofHours(48).toMillis()
internal val GRACE = Duration.ofMinutes(15).toMillis()

// The floating start date remains stable when the device moves to another time zone.
internal fun Event.occurrenceKey(): String {
    val encoder = Base64.getUrlEncoder().withoutPadding()
    return listOf(accountId, calendarId, eventId, allDayStartDate ?: startUtcMillis.toString())
        .joinToString(".") { encoder.encodeToString(it.toByteArray(Charsets.UTF_8)) }
}

internal data class Reminder(val occurrence: String, val offset: Int, val due: Long, val end: Long) {
    val key = "$occurrence:$offset"
}

internal fun Event.reminder(zone: ZoneId): Reminder? {
    if (!isReminderOn || isCancelled || responseStatus == "declined" || reminderMinutesBeforeStart < 0) return null
    val due = start(zone).toInstant().toEpochMilli() - reminderMinutesBeforeStart * MINUTE
    return Reminder(occurrenceKey(), reminderMinutesBeforeStart, due, end(zone).toInstant().toEpochMilli())
}

internal data class ReminderPlan(
    val cancel: Set<String>, val schedule: Map<String, Long>, val deliver: List<Reminder>,
    val desired: Map<String, Long>,
)

internal fun planReminders(reminders: List<Reminder>, now: Long, scheduled: Map<String, Long>,
    fired: Set<String>, snoozes: Map<String, Long>, rearm: Boolean = false): ReminderPlan {
    val desired = mutableMapOf<String, Long>()
    val deliver = mutableListOf<Reminder>()
    for (reminder in reminders.distinctBy { it.key }) {
        val due = snoozes[reminder.key] ?: if (reminder.key in fired) continue else reminder.due
        if (due !in (now - GRACE)..(now + HORIZON) || due > reminder.end) continue
        if (due < now && reminder.end <= now) continue
        if (due <= now) deliver += reminder else desired[reminder.occurrence] = due
    }
    return ReminderPlan(scheduled.keys - desired.keys, desired.filter { (id, due) -> rearm || scheduled[id] != due },
        deliver, desired)
}
