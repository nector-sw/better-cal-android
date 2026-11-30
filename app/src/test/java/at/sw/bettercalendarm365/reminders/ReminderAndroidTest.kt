package at.sw.bettercalendarm365.reminders

import android.app.*
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.ui.eventAddress
import java.time.*
import kotlinx.coroutines.flow.first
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

    @Test fun allDayTextUsesTheLocalDayInBothLanguages() {
        val zone = ZoneId.of("America/Los_Angeles")
        val day = LocalDate.of(2026, 5, 12)
        val row = Entry(event.copy(isAllDay = true, allDayStartDate = day.toString(),
            allDayEndDate = day.plusDays(1).toString(), reminder = 1080), "Team", null, "")
        val reminder = row.event.reminder(zone)!!
        for ((locale, tomorrow) in listOf(java.util.Locale.US to "All day · tomorrow", java.util.Locale.GERMANY to "Ganztägig · morgen")) {
            val context = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(locale) })
            fun text(now: Long) = reminderNotification(context, row, reminder, now, zone).extras.getString(Notification.EXTRA_TEXT)
            assertEquals("$tomorrow · Raum West · Team", text(reminder.due))
            val date = at.sw.bettercalendarm365.ui.dateLabel(day, locale)
            assertEquals("${context.getString(R.string.all_day)} · $date · Raum West · Team", text(reminder.due - 1440 * MINUTE))
        }
    }

    @Test fun cachedNotificationAndDeepLinkSurviveSignInNeededUntilAccountRemoval() = runBlocking {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationsEnabled(true)
        val account = Account("acct", "Lab", "", "lab.example", state = AccountState.SIGNED_IN, msalId = "binding")
        app.db.dao().insert(account)
        app.db.dao().insertCalendars(listOf(CalendarRow("acct", "cal", "Team", null, true, true, true)))
        val now = System.currentTimeMillis()
        val due = event.copy(startUtcMillis = now + 14 * MINUTE, endUtcMillis = now + 74 * MINUTE)
        app.db.events().put(listOf(due))
        reconcileReminders(app)
        val tag = manager.activeNotifications.single().tag
        app.db.dao().update(account.copy(state = AccountState.SIGN_IN_NEEDED))
        reconcileReminders(app)
        assertEquals(tag, manager.activeNotifications.single().tag)
        fun detail() = app.db.events().detail(due.accountId, due.calendarId, due.eventId)
        assertEquals(due, detail().first()?.event)
        app.db.dao().delete(account)
        reconcileReminders(app)
        assertTrue(manager.activeNotifications.isEmpty())
        assertNull(detail().first())
    }

    @Test fun existingSnoozeSurvivesKeyUpgradeAndFirstSyncWithMeetingUid() = runBlocking {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationsEnabled(true)
        app.db.dao().insert(Account("acct", "Lab", "", "lab.example"))
        app.db.dao().insertCalendars(listOf(CalendarRow("acct", "cal", "Team", null, true, true, true)))
        val now = System.currentTimeMillis()
        val due = event.copy(startUtcMillis = now + 14 * MINUTE, endUtcMillis = now + 74 * MINUTE)
        val legacyKey = "${due.occurrenceKey()}:${due.reminder}"
        app.getSharedPreferences("reminder_fired", 0).edit().putLong(legacyKey, due.endUtcMillis + GRACE).commit()
        val snoozes = app.getSharedPreferences("reminder_snoozes", 0)
        snoozes.edit().putLong(legacyKey, now + 5 * MINUTE).commit()
        for (row in listOf(due, due.copy(iCalUId = "meeting"))) {
            app.db.events().put(listOf(row))
            reconcileReminders(app)
            assertTrue(manager.activeNotifications.isEmpty())
            assertEquals(mapOf(row.reminder(ZoneOffset.UTC)!!.key to now + 5 * MINUTE), snoozes.all)
        }
    }

    @Test fun calendarCopiesProduceOneNotificationAndOpenThePreferredCalendar() = runBlocking {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationsEnabled(true)
        for (id in listOf("acct", "second")) app.db.dao().insert(Account(id, id, "", "lab.example"))
        val own = CalendarRow("acct", "cal", "Own", null, true, true, true)
        app.db.dao().insertCalendars(listOf(own.copy(id = "a-delegate", name = "Delegate", isDefault = false,
            hasExternalOwner = true), own, own.copy(accountKey = "second")))
        val now = System.currentTimeMillis()
        val due = event.copy(startUtcMillis = now + 14 * MINUTE, endUtcMillis = now + 74 * MINUTE)
        val rows = listOf(due.copy(iCalUId = "meeting", subject = "Own title"),
            due.copy(calendarId = "a-delegate", iCalUId = "meeting", subject = "Delegate title", eventId = "copy"),
            due.copy(eventId = "legacy"), due.copy(accountId = "second", eventId = "legacy"),
            due.copy(eventId = "other", subject = "Own title", iCalUId = "different-meeting"),
            due.copy(eventId = "partial", subject = "Partial sync"),
            due.copy(calendarId = "a-delegate", eventId = "partial-copy", subject = "Partial sync", iCalUId = "known"))
        app.db.events().put(rows)
        reconcileReminders(app)
        fun targets() = manager.activeNotifications.associate {
            it.tag to shadowOf(it.notification.contentIntent).savedIntent.eventAddress()
        }
        val expected = rows.filter { it.eventId != "copy" }.associate {
            it.reminder(ZoneOffset.UTC)!!.key to listOf(it.accountId, it.calendarId, it.eventId)
        }
        assertEquals(expected, targets())

        // Both notifications are already posted when sync identifies the preferred copy.
        val partial = rows.single { it.eventId == "partial" }
        val identified = partial.copy(iCalUId = "known")
        app.db.events().put(listOf(identified))
        reconcileReminders(app)
        assertEquals(expected - partial.reminder(ZoneOffset.UTC)!!.key +
            (identified.reminder(ZoneOffset.UTC)!!.key to listOf("acct", "cal", "partial")), targets())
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
        val due = event.copy(startUtcMillis = now + 3 * MINUTE, endUtcMillis = now + 74 * MINUTE, reminder = 4)
        val future = event.copy(eventId = "future", startUtcMillis = now + 30 * MINUTE, endUtcMillis = now + 90 * MINUTE)
        db.events().put(listOf(due, future))
        val key = due.reminder(ZoneOffset.UTC)!!.key
        fun fireAlarms() = alarms.scheduledAlarms.filter { shadowOf(it.operation).savedIntent.action == FIRE }
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        reconcileReminders(app)
        assertTrue(fireAlarms().single().isAllowWhileIdle)
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, fireAlarms().single().windowLengthMs)
        assertEquals(key, manager.activeNotifications.single().tag)
        db.events().put(listOf(due.copy(location = "Room B", joinUrl = "https://meet.example/new")))
        reconcileReminders(app)
        val updated = manager.activeNotifications.single().notification
        assertTrue(updated.extras.getString(Notification.EXTRA_TEXT)!!.contains("Room B"))
        assertEquals("https://meet.example/new", shadowOf(updated.actions.first().actionIntent).savedIntent.dataString)
        assertTrue(updated.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        db.events().put(listOf(due.copy(endUtcMillis = now + 4 * MINUTE)))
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
        assertEquals(1, fireAlarms().size)
        db.dao().update(account.copy(state = AccountState.ERROR, lastError = "io_error"))
        reconcileReminders(app)
        assertEquals(1, fireAlarms().size)
        app.setRemindersEnabled(false)
        assertTrue(fireAlarms().isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
