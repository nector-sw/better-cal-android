package at.sw.bettercalendarm365.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE calendars ADD COLUMN groupId TEXT")
        db.execSQL("ALTER TABLE accounts ADD COLUMN pendingClaims TEXT")
        db.execSQL("""CREATE TABLE events (
            accountId TEXT NOT NULL, calendarId TEXT NOT NULL, eventId TEXT NOT NULL,
            startUtcMillis INTEGER NOT NULL, endUtcMillis INTEGER NOT NULL, subject TEXT NOT NULL,
            seriesMasterId TEXT, type TEXT, isAllDay INTEGER NOT NULL, allDayStartDate TEXT, allDayEndDate TEXT,
            location TEXT NOT NULL, organizerName TEXT NOT NULL, organizerAddress TEXT NOT NULL,
            attendees TEXT NOT NULL, responseStatus TEXT NOT NULL, showAs TEXT NOT NULL, sensitivity TEXT NOT NULL,
            isCancelled INTEGER NOT NULL, isOnlineMeeting INTEGER NOT NULL, joinUrl TEXT, webLink TEXT,
            categories TEXT NOT NULL, bodyText TEXT NOT NULL, lastModified TEXT, changeKey TEXT,
            searchText TEXT NOT NULL, bodySearchText TEXT NOT NULL,
            PRIMARY KEY(accountId, calendarId, eventId),
            FOREIGN KEY(accountId, calendarId) REFERENCES calendars(accountKey, id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_events_accountId_calendarId_startUtcMillis ON events(accountId, calendarId, startUtcMillis)")
        db.execSQL("""CREATE TABLE sync_state (
            accountId TEXT NOT NULL, calendarId TEXT NOT NULL, windowStart TEXT, windowEnd TEXT,
            lastSyncAt INTEGER, lastFullSyncAt INTEGER, lastError TEXT, PRIMARY KEY(accountId, calendarId),
            FOREIGN KEY(accountId, calendarId) REFERENCES calendars(accountKey, id) ON DELETE CASCADE)""")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE accounts ADD COLUMN mail TEXT")
        db.execSQL("ALTER TABLE calendars ADD COLUMN ownerAddress TEXT")
        db.execSQL("ALTER TABLE events ADD COLUMN isOrganizer INTEGER")
        db.execSQL("ALTER TABLE events ADD COLUMN reminder INTEGER")
        db.execSQL("ALTER TABLE events ADD COLUMN recurrence TEXT")
        db.execSQL("ALTER TABLE events ADD COLUMN hasMeetingLink INTEGER NOT NULL DEFAULT 0")
    }
}
