package at.sw.bettercalendarm365.reminders

import android.app.*
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.ui.eventAddress
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Implementation

@Implements(AlarmManager::class)
class RejectExactAlarm : ShadowAlarmManager() {
    companion object { var denyAccess = false }

    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, time: Long, operation: PendingIntent) {
        if (denyAccess) throw SecurityException("Exact access changed")
        throw IllegalStateException("Alarm rejected")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE")
class ReminderAndroidTest {
    private val app get() = RuntimeEnvironment.getApplication() as CalendarApplication
    private val time = Instant.parse("2026-01-12T10:00:00Z").toEpochMilli()
    private val event = Event("acct", "cal", "event/id", time, time + 60 * MINUTE, subject = "Planung",
        location = "Raum West", reminder = 15)

    @Test fun contentShowsActualTimeAndOnlyOffersUsableMeetingLinks() {
        app.ensureReminderChannel()
        val manager = app.getSystemService(NotificationManager::class.java)!!
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(CHANNEL).importance)
        for (link in listOf(null, "", "https://meet.example/session")) {
            val row = Entry(event.copy(joinUrl = link), "Team", null, "Lab")
            val notification = reminderNotification(app, row, event.reminder(ZoneOffset.UTC)!!, time - 15 * MINUTE, ZoneOffset.UTC)
            assertEquals("Planung", notification.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("in 15 Min · 10:00–11:00 · Raum West · Team", notification.extras.getString(Notification.EXTRA_TEXT))
            val labels = notification.actions.map { it.title.toString() }
            assertEquals(!link.isNullOrBlank(), app.getString(R.string.join_teams) in labels)
            if (!link.isNullOrBlank()) assertEquals(link, shadowOf(notification.actions.first().actionIntent).savedIntent.dataString)
            assertTrue(labels.containsAll(listOf("Schlummern (5 Min)", "Verwerfen")))
            assertEquals(listOf("acct", "cal", "event/id"), shadowOf(notification.contentIntent).savedIntent.eventAddress())
        }
    }

    @Test fun pointEventCanFireLateAndHasTimeToBeRead() = runBlocking {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationsEnabled(true)
        app.db.dao().insert(Account("acct", "Lab", "", "lab.example", state = AccountState.SIGNED_IN, msalId = "binding"))
        app.db.dao().insertCalendars(listOf(CalendarRow("acct", "cal", "Team", null, true, true, true)))
        val start = System.currentTimeMillis() - 10 * MINUTE
        app.db.events().put(listOf(event.copy(startUtcMillis = start, endUtcMillis = start, reminder = 0)))
        reconcileReminders(app)
        val notification = manager.activeNotifications.single().notification
        assertTrue(notification.timeoutAfter >= GRACE)
        assertFalse(notification.actions.any { it.title == app.getString(R.string.snooze) })
        reconcileReminders(app, DISMISS, manager.activeNotifications.single().tag)
        reconcileReminders(app)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test @Config(shadows = [RejectExactAlarm::class])
    fun exactAlarmExceptionsReplaceTheSameDeadlineWithAnInexactAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        for (denied in listOf(true, false)) {
            RejectExactAlarm.denyAccess = denied
            scheduleMidnight(app)
            val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!).scheduledAlarms.single()
            assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm.windowLengthMs)
        }
    }

    @Test fun midnightRefreshKeepsOneAlarmAtTheNextLocalDayBoundary() {
        val now = ZonedDateTime.now()
        val nextDay = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        repeat(2) { scheduleMidnight(app) }
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java)!!).scheduledAlarms
        val midnight = alarms.single { shadowOf(it.operation).savedIntent.action == MIDNIGHT }
        assertEquals(nextDay, midnight.triggerAtMs)
        assertTrue(midnight.isAllowWhileIdle)
    }

    @Test fun rearmSnoozeAndSelectionUsePersistedRoomAndAlarmState() = runBlocking {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationsEnabled(true)
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        val db = app.db
        val account = Account("acct", "Lab", "", "lab.example", state = AccountState.SIGNED_IN, msalId = "binding")
        db.dao().insert(account)
        db.dao().insertCalendars(listOf(CalendarRow("acct", "cal", "Team", null, true, true, true)))
        val now = System.currentTimeMillis()
        val due = event.copy(startUtcMillis = now + 14 * MINUTE, endUtcMillis = now + 74 * MINUTE)
        val future = event.copy(eventId = "future", startUtcMillis = now + 30 * MINUTE, endUtcMillis = now + 90 * MINUTE)
        db.events().put(listOf(due, future))
        val key = due.reminder(ZoneOffset.UTC)!!.key
        fun fireAlarms() = alarms.scheduledAlarms.filter { shadowOf(it.operation).savedIntent.action == FIRE }
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        reconcileReminders(app)
        assertTrue(fireAlarms().single().isAllowWhileIdle)
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, fireAlarms().single().windowLengthMs)
        assertEquals(key, manager.activeNotifications.single().tag)
        db.events().put(listOf(due.copy(location = "Room B", joinUrl = "https://meet.example/new",
            startUtcMillis = due.startUtcMillis + MINUTE)))
        reconcileReminders(app)
        val updated = manager.activeNotifications.single().notification
        assertTrue(updated.extras.getString(Notification.EXTRA_TEXT)!!.contains("Room B"))
        assertEquals("https://meet.example/new", shadowOf(updated.actions.first().actionIntent).savedIntent.dataString)
        assertTrue(updated.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        db.events().put(listOf(due.copy(endUtcMillis = now + 4 * MINUTE, startUtcMillis = now)))
        reconcileReminders(app, SNOOZE, key)
        assertFalse(manager.activeNotifications.single().notification.actions.any { it.title == app.getString(R.string.snooze) })
        db.events().put(listOf(due))
        reconcileReminders(app, SNOOZE, key)
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(fireAlarms().single().triggerAtMs < future.startUtcMillis - 15 * MINUTE)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        reconcileReminders(app)
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, fireAlarms().single().windowLengthMs)
        reconcileReminders(app, SNOOZE, key)
        assertEquals(1, fireAlarms().size)
        db.dao().select("acct", "cal", false)
        reconcileReminders(app)
        assertTrue(fireAlarms().isEmpty())
        db.dao().select("acct", "cal", true)
        db.dao().update(account.copy(state = AccountState.SIGN_IN_NEEDED))
        reconcileReminders(app)
        assertTrue(fireAlarms().isEmpty())
        db.dao().update(account.copy(state = AccountState.ERROR, lastError = "io_error"))
        reconcileReminders(app)
        assertEquals(1, fireAlarms().size)
        app.setRemindersEnabled(false)
        assertTrue(fireAlarms().isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
