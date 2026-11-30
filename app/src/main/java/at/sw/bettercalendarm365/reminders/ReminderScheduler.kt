package at.sw.bettercalendarm365.reminders

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.widget.refreshAgenda
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime

internal const val MIDNIGHT = "calendar.midnight"
private const val ENABLED = "enabled"
private val lock = Mutex()

internal val Context.reminderSettings get() = getSharedPreferences("reminder_settings", Context.MODE_PRIVATE)
internal val Context.remindersEnabled get() = reminderSettings.getBoolean(ENABLED, true)
internal suspend fun Context.setRemindersEnabled(enabled: Boolean) {
    reminderSettings.edit().putBoolean(ENABLED, enabled).apply()
    reconcileReminders(this)
}

private fun AlarmManager.arm(time: Long, operation: PendingIntent) {
    try {
        if (canScheduleExactAlarms()) {
            setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, operation)
            return
        }
    } catch (_: SecurityException) {
        // Exact access was revoked.
    } catch (_: IllegalStateException) {
        // Retry through the inexact API when the system refuses an exact alarm.
    }
    setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, operation)
}

internal fun scheduleMidnight(context: Context) {
    val now = ZonedDateTime.now()
    val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
    context.getSystemService(AlarmManager::class.java)!!.arm(midnight.toInstant().toEpochMilli(),
        reminderIntent(context, MIDNIGHT, "midnight"))
}

private fun SharedPreferences.times(): Map<String, Long> = all.mapValues { it.value as Long }
private fun SharedPreferences.replaceTimes(values: Map<String, Long>) {
    if (values == all) return
    edit().apply { clear(); values.forEach { (key, value) -> putLong(key, value) } }.commit()
}

internal suspend fun reconcileReminders(context: Context, action: String? = null, key: String? = null) = withContext(Dispatchers.IO) {
    lock.withLock {
        val app = context.applicationContext as CalendarApplication
        app.ensureReminderChannel()
        val now = ZonedDateTime.now()
        val millis = now.toInstant().toEpochMilli()
        val enabled = app.remindersEnabled && app.notificationsAllowed()
        val rows = if (enabled) app.db.events().reminders(now.toLocalDate().toString(), millis, millis + HORIZON, millis - GRACE) else emptyList()
        val entries = rows.map { it.entry() }.mapNotNull { row -> row.event.reminder(now.zone)?.let { it to row } }.toMap()
        val current = entries.keys.associateBy { it.key }
        val fired = app.getSharedPreferences("reminder_fired", Context.MODE_PRIVATE)
        val snoozed = app.getSharedPreferences("reminder_snoozes", Context.MODE_PRIVATE)
        val history = fired.times().mapValues { (id, expiry) ->
            current[id]?.let { maxOf(expiry, it.end + GRACE) } ?: expiry
        }.filterValues { it >= millis }.toMutableMap()
        val snoozes = snoozed.times().filter { (id, time) ->
            id in current && time >= millis - GRACE && time < current.getValue(id).end
        }.toMutableMap()
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val posted = manager.activeNotifications.filter { it.notification.channelId == CHANNEL }
        val canSnooze = action == SNOOZE && key != null && posted.any { it.tag == key } &&
            current[key]?.canSnooze(millis) == true
        if (canSnooze) snoozes[requireNotNull(key)] = millis + 5 * MINUTE

        // One stable PendingIntent replaces the entire future plan in one AlarmManager call.
        // A receiver (including a stale delivery) always reads the latest Room snapshot.
        val plan = planReminders(current.values, millis, history.keys, snoozes)
        val alarms = app.getSystemService(AlarmManager::class.java)!!
        val wakeup = reminderIntent(app, FIRE, "next")
        if (plan.nextDeadline == null) alarms.cancel(wakeup) else alarms.arm(plan.nextDeadline, wakeup)

        snoozed.replaceTimes(snoozes)
        for (active in posted) {
            val reminder = current[active.tag]
            if (reminder == null || (active.tag == key && (action == DISMISS || canSnooze))) {
                manager.cancel(active.tag, active.id)
            } else {
                val updated = reminderNotification(app, entries.getValue(reminder), reminder, millis, now.zone)
                if (updated.displayChanged(active.notification)) manager.notify(active.tag, active.id, updated)
            }
        }
        for (reminder in plan.deliver) {
            val notification = reminderNotification(app, entries.getValue(reminder), reminder, millis, now.zone)
            history[reminder.key] = reminder.end + GRACE
            snoozes.remove(reminder.key)
            // Persist before posting so a receiver restart cannot replay the sound.
            fired.replaceTimes(history)
            snoozed.replaceTimes(snoozes)
            manager.notify(reminder.key, 1, notification)
        }
        fired.replaceTimes(history)
        snoozed.replaceTimes(snoozes)
    }
}

internal suspend fun refreshCalendarSurfaces(context: Context) {
    try {
        reconcileReminders(context)
        scheduleMidnight(context)
    } finally {
        refreshAgenda(context)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    FIRE, SNOOZE, DISMISS -> reconcileReminders(context, intent.action, intent.data?.schemeSpecificPart)
                    else -> refreshCalendarSurfaces(context)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
