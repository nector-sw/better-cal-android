package at.sw.bettercalendarm365.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE calendars ADD COLUMN isPerson INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE events ADD COLUMN isFreeBusy INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE calendar_columns (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, position INTEGER NOT NULL)")
        db.execSQL("""CREATE TABLE column_calendars (columnId INTEGER NOT NULL, accountKey TEXT NOT NULL, calendarId TEXT NOT NULL,
            PRIMARY KEY(columnId, accountKey, calendarId),
            FOREIGN KEY(columnId) REFERENCES calendar_columns(id) ON DELETE CASCADE,
            FOREIGN KEY(accountKey, calendarId) REFERENCES calendars(accountKey, id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_column_calendars_accountKey_calendarId ON column_calendars(accountKey, calendarId)")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sync_state ADD COLUMN freeBusyUnavailable INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE column_calendars RENAME TO old_column_calendars")
        db.execSQL("""CREATE TABLE column_calendars (columnId INTEGER NOT NULL, accountKey TEXT NOT NULL, calendarId TEXT NOT NULL,
            PRIMARY KEY(columnId, accountKey, calendarId),
            FOREIGN KEY(columnId) REFERENCES calendar_columns(id) ON DELETE CASCADE,
            FOREIGN KEY(accountKey) REFERENCES accounts(`key`) ON DELETE CASCADE)""")
        db.execSQL("INSERT INTO column_calendars SELECT columnId, accountKey, calendarId FROM old_column_calendars")
        db.execSQL("DROP TABLE old_column_calendars")
        db.execSQL("CREATE INDEX index_column_calendars_accountKey_calendarId ON column_calendars(accountKey, calendarId)")
    }
}
