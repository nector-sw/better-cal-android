package at.sw.bettercalendarm365.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_PEOPLE = object : Migration(2, 3) {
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
