package at.sw.bettercalendarm365.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), CalendarDatabase::class.java)

    @Test fun reminderMigrationAddsDisabledDefaultsToCachedEvents() {
        val name = "upgrade-reminders"
        helper.createDatabase(name, 2).use { db ->
            db.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state) VALUES ('a','Lab','','lab.example','SIGNED_IN')")
            db.execSQL("INSERT INTO calendars VALUES ('a','c','Team',NULL,0,1,1,NULL)")
            db.execSQL("""INSERT INTO events(accountId,calendarId,eventId,startUtcMillis,endUtcMillis,subject,isAllDay,
                location,organizerName,organizerAddress,attendees,responseStatus,showAs,sensitivity,isCancelled,
                isOnlineMeeting,categories,bodyText,searchText,bodySearchText)
                VALUES ('a','c','e',1,2,'Meeting',0,'','','','[]','','','',0,0,'[]','','','')""")
        }
        helper.runMigrationsAndValidate(name, 3, true, MIGRATION_REMINDERS).use { db ->
            db.query("SELECT subject,isReminderOn,reminderMinutesBeforeStart FROM events").use {
                assertTrue(it.moveToFirst())
                assertEquals("Meeting", it.getString(0))
                assertEquals(0, it.getInt(1))
                assertEquals(0, it.getInt(2))
            }
        }
    }

    @Test fun versionOneSelectionAndLoginSurviveUpgrade() {
        val name = "upgrade-test"
        helper.createDatabase(name, 1).use {
            it.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state) VALUES ('a','Lab','','lab.example','SIGNED_IN')")
            it.execSQL("INSERT INTO calendars VALUES ('a','c','Team',NULL,0,1,1)")
        }
        helper.runMigrationsAndValidate(name, 2, true, MIGRATION_1_2).use { db ->
            db.query("SELECT selected, pendingClaims, groupId FROM calendars JOIN accounts ON key=accountKey").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
            }
        }
    }
}
