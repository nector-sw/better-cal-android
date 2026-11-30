package at.sw.bettercalendarm365.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE calendars ADD COLUMN hasExternalOwner INTEGER NOT NULL DEFAULT 0")
        db.execSQL("""UPDATE calendars SET hasExternalOwner = 1
            WHERE trim(coalesce(ownerAddress,'')) != '' AND NOT EXISTS (
                SELECT 1 FROM accounts WHERE accounts.key = calendars.accountKey AND
                (trim(ownerAddress) = mail COLLATE NOCASE OR trim(ownerAddress) = upn COLLATE NOCASE))""")
    }
}
