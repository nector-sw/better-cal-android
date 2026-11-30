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
    if (canScheduleExactAlarms()) {
        try {
            setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, operation)
            return
        } catch (_: SecurityException) {
            // Exact alarm access can change between checking and scheduling.
        }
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

internal suspend fun reconcileReminders(context: Context, action: String? = null, key: String? = null,
    rearm: Boolean = false) = withContext(Dispatchers.IO) {
    lock.withLock {
        val app = context.applicationContext as CalendarApplication
        app.ensureReminderChannel()
        val now = ZonedDateTime.now()
        val millis = now.toInstant().toEpochMilli()
        val enabled = app.remindersEnabled && app.notificationsAllowed()
        val rows = if (enabled) app.db.events().reminders(now.toLocalDate().toString(), millis, millis + HORIZON) else emptyList()
        val entries = rows.mapNotNull { row -> row.event.reminder(now.zone)?.let { it to row } }.toMap()
        val current = entries.keys.associateBy { it.key }
        val scheduled = app.getSharedPreferences("reminder_alarms", Context.MODE_PRIVATE)
        val fired = app.getSharedPreferences("reminder_fired", Context.MODE_PRIVATE)
        val snoozed = app.getSharedPreferences("reminder_snoozes", Context.MODE_PRIVATE)
        val history = fired.times().filterValues { it >= millis }.toMutableMap()
        val snoozes = snoozed.times().filter { (id, time) ->
            id in current && time >= millis - GRACE && time < current.getValue(id).end
        }.toMutableMap()
        val manager = app.getSystemService(NotificationManager::class.java)!!
        for (posted in manager.activeNotifications) {
            if (posted.notification.channelId == CHANNEL && (posted.tag !in current ||
                    (posted.tag == key && (action == DISMISS || action == SNOOZE)))) {
                manager.cancel(posted.tag, posted.id)
            }
        }
        if (action == SNOOZE && key != null && key in history && key in current &&
            millis + 5 * MINUTE < current.getValue(key).end) snoozes[key] = millis + 5 * MINUTE
        // Android consumes one-shot alarms even if the wall clock just moved backwards.
        val pending = scheduled.times().let { if (action == FIRE && key != null) it - key else it }
        val plan = planReminders(entries.keys.toList(), millis, pending, history.keys, snoozes, rearm)
        val alarms = app.getSystemService(AlarmManager::class.java)!!
        for (id in plan.cancel) alarms.cancel(reminderIntent(app, FIRE, id))
        for ((id, time) in plan.schedule) alarms.arm(time, reminderIntent(app, FIRE, id))
        scheduled.replaceTimes(plan.desired)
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

internal suspend fun refreshCalendarSurfaces(context: Context, rearm: Boolean = false) {
    reconcileReminders(context, rearm = rearm)
    scheduleMidnight(context)
    refreshAgenda(context)
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    FIRE, SNOOZE, DISMISS -> reconcileReminders(context, intent.action, intent.data?.schemeSpecificPart)
                    else -> refreshCalendarSurfaces(context, rearm = true)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
