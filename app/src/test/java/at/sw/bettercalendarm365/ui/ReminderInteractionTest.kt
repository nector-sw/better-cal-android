package at.sw.bettercalendarm365.ui

import android.Manifest
import android.app.NotificationManager
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.reminders.remindersEnabled
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS")
class ReminderInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as CalendarApplication

    @Test fun permissionIsRequestedOnlyOnFirstSignIn() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val inputs = mutableListOf<Any?>()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) { inputs.add(input) }
            }
        }
        var signedIn by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { AskForReminders(signedIn) }
        }
        compose.runOnIdle { assertTrue(inputs.isEmpty()); signedIn = true }
        compose.runOnIdle { signedIn = false }
        compose.runOnIdle { signedIn = true }
        compose.runOnIdle { assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), inputs) }
    }

    @Test fun diagnosticsCanDisableRemindersAndOpenNotificationSettings() {
        shadowOf(app.getSystemService(NotificationManager::class.java)!!).setNotificationsEnabled(false)
        compose.setContent { Column { ReminderSettings() } }
        compose.onNodeWithText("Show reminders").assertIsOn().performClick()
        compose.waitUntil(5000) { !app.remindersEnabled }
        compose.onNodeWithText("Reminder notifications are blocked.").assertIsDisplayed()
        compose.onNodeWithText("Notification settings").performClick()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(app.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun linkedDetailUsesSelectedRoomEventAndClosesOnRemoval() {
        val event = Event("acct", "cal", "id/1", 0, 60_000, subject = "Design review")
        val address = eventIntent(app, event).eventAddress()!!
        runBlocking {
            app.db.dao().insert(Account("acct", "Lab", "", "lab.example", state = AccountState.SIGNED_IN, msalId = "binding"))
            app.db.dao().insertCalendars(listOf(CalendarRow("acct", "cal", "Team", null, true, true, true)))
            app.db.events().put(listOf(event))
        }
        var open by mutableStateOf(true)
        compose.setContent { if (open) LinkedEvent(app.repository, address) { open = false } }
        compose.waitUntilExactlyOneExists(hasText("Design review"), 5000)
        runBlocking { app.db.dao().select("acct", "cal", false) }
        compose.waitUntil(5000) { !open }
    }
}
