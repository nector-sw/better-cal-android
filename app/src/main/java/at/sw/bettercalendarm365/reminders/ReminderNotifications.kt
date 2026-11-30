package at.sw.bettercalendarm365.reminders

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.Entry
import at.sw.bettercalendarm365.ui.eventIntent
import at.sw.bettercalendarm365.ui.hourFormat
import at.sw.bettercalendarm365.ui.dateLabel
import java.time.Instant
import java.time.ZoneId

internal const val CHANNEL = "event_reminders"
internal const val FIRE = "reminder.fire"
internal const val SNOOZE = "reminder.snooze"
internal const val DISMISS = "reminder.dismiss"
private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

internal fun reminderIntent(context: Context, action: String, key: String): PendingIntent =
    PendingIntent.getBroadcast(context, key.hashCode(), Intent(context, ReminderReceiver::class.java)
        .setAction(action).setData(Uri.fromParts("reminder", key, null)), FLAGS)

internal fun Context.notificationsAllowed(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)!!
    return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

internal fun Context.ensureReminderChannel() {
    getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
        NotificationChannel(CHANNEL, getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH))
}

internal fun Reminder.canSnooze(now: Long) = now + 5 * MINUTE < end

internal fun Notification.displayChanged(previous: Notification): Boolean =
    extras.getString("reminderKey") != previous.extras.getString("reminderKey") || contentIntent != previous.contentIntent ||
        extras.getString(Notification.EXTRA_TITLE) != previous.extras.getString(Notification.EXTRA_TITLE) ||
        extras.getString(Notification.EXTRA_TEXT) != previous.extras.getString(Notification.EXTRA_TEXT) ||
        actions.map { it.title to it.actionIntent } != previous.actions.map { it.title to it.actionIntent } ||
        extras.getLong("eventEnd") != previous.extras.getLong("eventEnd")

internal fun reminderNotification(context: Context, row: Entry, reminder: Reminder, now: Long, zone: ZoneId): Notification {
    val event = row.event
    val start = event.start(zone)
    val timing = if (event.isAllDay) {
        val tomorrow = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
        val day = start.toLocalDate()
        if (day == tomorrow) context.getString(R.string.reminder_all_day_tomorrow)
        else context.getString(R.string.all_day) + " · " + dateLabel(day, context.resources.configuration.locales[0])
    } else {
        val minutes = (start.toInstant().toEpochMilli() - now + MINUTE - 1) / MINUTE
        val range = "${start.format(hourFormat)}–${event.end(zone).format(hourFormat)}"
        if (minutes > 0) context.getString(R.string.reminder_in, minutes) + " · " + range else range
    }
    val text = listOf(timing, event.location, row.calendarName).filter(String::isNotBlank).joinToString(" · ")
    val open = eventIntent(context, event).setData(Uri.fromParts("event", reminder.occurrence, null))
    val builder = Notification.Builder(context, CHANNEL)
        .setOnlyAlertOnce(true).addExtras(android.os.Bundle().apply {
            putLong("eventEnd", reminder.end)
            putString("reminderKey", reminder.key)
        })
        .setSmallIcon(R.drawable.ic_reminder).setContentTitle(event.subject.ifBlank { context.getString(R.string.untitled) })
        .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
        .setContentIntent(PendingIntent.getActivity(context, reminder.occurrence.hashCode(), open, FLAGS))
        .setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true).setTimeoutAfter((reminder.end - now).coerceAtLeast(GRACE))
    fun action(label: Int, intent: PendingIntent) {
        builder.addAction(Notification.Action.Builder(null, context.getString(label), intent).build())
    }
    event.joinUrl?.let(Uri::parse)?.takeIf { it.scheme.equals("https", true) && !it.host.isNullOrEmpty() }?.let {
        action(R.string.join_teams, PendingIntent.getActivity(context, reminder.key.hashCode(), Intent(Intent.ACTION_VIEW, it), FLAGS))
    }
    if (reminder.canSnooze(now)) action(R.string.snooze, reminderIntent(context, SNOOZE, reminder.key))
    action(R.string.dismiss_reminder, reminderIntent(context, DISMISS, reminder.key))
    return builder.build()
}
