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

    @Test fun versionTwoPreservesCalendarPermissionsAndCachedEvent() {
        val name = "v2-upgrade"
        helper.createDatabase(name, 2).use { db ->
            db.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state) VALUES ('a','Lab','','lab.example','SIGNED_IN')")
            db.execSQL("INSERT INTO calendars VALUES ('a','c','Team',NULL,1,1,1,NULL)")
            db.execSQL("""INSERT INTO events VALUES ('a','c','e',1,2,'Plan',NULL,NULL,0,NULL,NULL,'','','','[]','','','',0,0,NULL,NULL,'[]','',NULL,NULL,'','')""")
        }
        helper.runMigrationsAndValidate(name, 3, true, MIGRATION_2_3).use { db ->
            db.query("SELECT canEdit, subject, isOrganizer, reminder, recurrence FROM calendars JOIN events ON calendarId=id").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
                assertEquals("Plan", it.getString(1))
                for (column in 2..4) assertTrue(it.isNull(column))
            }
        }
    }

    @Test fun editingDatabaseGainsPeopleColumnsWithoutChangingEventMetadata() {
        val name = "v3-upgrade"
        helper.createDatabase(name, 3).use { db ->
            db.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state) VALUES ('a','Lab','','lab.example','SIGNED_IN')")
            db.execSQL("INSERT INTO calendars(accountKey,id,name,canEdit,isDefault,selected,ownerAddress) VALUES ('a','c','Team',1,1,1,'owner@lab.example')")
            db.execSQL("""INSERT INTO events VALUES ('a','c','e',1,2,'Plan',NULL,NULL,0,NULL,NULL,'','','','[]','','','',0,0,NULL,NULL,'[]','',NULL,NULL,'','',1,15,NULL,1)""")
        }
        helper.runMigrationsAndValidate(name, 4, true, MIGRATION_3_4).use { db ->
            db.query("SELECT ownerAddress,selected,isPerson,isFreeBusy,reminder,hasMeetingLink FROM calendars JOIN events ON calendarId=id").use {
                assertTrue(it.moveToFirst())
                assertEquals("owner@lab.example", it.getString(0))
                assertEquals(listOf(1, 0, 0, 15, 1), (1..5).map(it::getInt))
            }
        }
    }

    @Test fun versionFourPreservesReminderAndResolvesCachedOwners() {
        val name = "v4-upgrade"
        helper.createDatabase(name, 4).use { db ->
            db.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state,mail) VALUES ('a','Lab','','lab.example','SIGNED_IN','me@lab.example')")
            for (owner in listOf("ME@lab.example","desk@lab.example")) {
                db.execSQL("INSERT INTO calendars(accountKey,id,name,canEdit,isDefault,selected,ownerAddress) VALUES ('a',?,'Team',0,0,1,?)", arrayOf(owner,owner))
            }
            db.execSQL("""INSERT INTO events VALUES ('a','ME@lab.example','e',1,2,'Plan',NULL,NULL,0,NULL,NULL,'','','','[]','','','',0,0,NULL,NULL,'[]','',NULL,NULL,'','',1,0,NULL,1,0)""")
        }
        helper.runMigrationsAndValidate(name, 5, true, MIGRATION_4_5).use { db ->
            db.query("SELECT hasExternalOwner FROM calendars ORDER BY id").use {
                assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
                assertTrue(it.moveToNext()); assertEquals(1, it.getInt(0))
            }
            db.query("SELECT reminder FROM events").use {
                assertTrue(it.moveToFirst()); assertFalse(it.isNull(0)); assertEquals(0, it.getInt(0))
            }
        }
    }

    @Test fun versionFiveMembershipSurvivesRemovingItsCachedCalendar() {
        val name = "v5-upgrade"
        helper.createDatabase(name, 5).use { db ->
            db.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state) VALUES ('a','Lab','','lab.example','SIGNED_IN')")
            db.execSQL("INSERT INTO calendars(accountKey,id,name,canEdit,isDefault,selected) VALUES ('a','c','Team',1,1,1)")
            db.execSQL("INSERT INTO calendar_columns VALUES (1,'First',0)")
            db.execSQL("INSERT INTO column_calendars VALUES (1,'a','c')")
        }
        helper.runMigrationsAndValidate(name, 6, true, MIGRATION_5_6).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM calendars")
            db.query("SELECT columnId,accountKey,calendarId FROM column_calendars").use {
                assertTrue(it.moveToFirst())
                assertEquals(listOf("1","a","c"), (0..2).map(it::getString))
            }
            db.execSQL("DELETE FROM accounts")
            db.query("SELECT * FROM column_calendars").use { assertFalse(it.moveToFirst()) }
        }
    }

    @Test fun cachedReminderWithoutUidSurvivesUpgrade() {
        val name = "reminder-uid-upgrade"
        helper.createDatabase(name, 6).use { db ->
            db.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state) VALUES ('a','Lab','','lab.example','SIGN_IN_NEEDED')")
            db.execSQL("INSERT INTO calendars(accountKey,id,name,canEdit,isDefault,selected) VALUES ('a','c','Team',1,1,1)")
            db.execSQL("""INSERT INTO events VALUES ('a','c','e',1,2,'Plan',NULL,NULL,0,NULL,NULL,'','','','[]','','','',0,0,NULL,NULL,'[]','',NULL,NULL,'','',1,15,NULL,0,0)""")
        }
        helper.runMigrationsAndValidate(name, 7, true).use { db ->
            db.query("SELECT subject, reminder, iCalUId FROM events").use {
                assertTrue(it.moveToFirst())
                assertEquals("Plan", it.getString(0))
                assertEquals(15, it.getInt(1))
                assertTrue(it.isNull(2))
            }
        }
    }

    @Test fun versionOneSelectionAndLoginSurviveUpgrade() {
        val name = "upgrade-test"
        helper.createDatabase(name, 1).use {
            it.execSQL("INSERT INTO accounts (key,label,clientId,tenant,state) VALUES ('a','Lab','','lab.example','SIGNED_IN')")
            it.execSQL("INSERT INTO calendars VALUES ('a','c','Team',NULL,0,1,1)")
        }
        helper.runMigrationsAndValidate(name, 8, true, MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).use { db ->
            db.query("SELECT selected, pendingClaims, groupId, grantedScopes, discoveryReport FROM calendars JOIN accounts ON key=accountKey").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertTrue(it.isNull(3))
                assertTrue(it.isNull(4))
            }
        }
    }
}
