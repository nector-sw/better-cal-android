package at.sw.bettercalendarm365.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class AccountState { SIGN_IN_NEEDED, SIGNED_IN, ERROR }

@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey val key: String,
    val label: String,
    val clientId: String,
    val tenant: String,
    val upn: String? = null,
    val displayName: String? = null,
    val state: AccountState = AccountState.SIGN_IN_NEEDED,
    val msalId: String? = null,
    val expiresAt: Long? = null,
    val lastError: String? = null,
    val pendingClaims: String? = null,
    val mail: String? = null,
    val grantedScopes: String? = null,
    val discoveryReport: String? = null,
)

@Entity(tableName = "calendars", primaryKeys = ["accountKey", "id"],
    foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["key"],
        childColumns = ["accountKey"], onDelete = ForeignKey.CASCADE)])
data class CalendarRow(
    val accountKey: String,
    val id: String,
    val name: String,
    val color: String?,
    val canEdit: Boolean,
    val isDefault: Boolean,
    val selected: Boolean,
    val groupId: String? = null,
    val ownerAddress: String? = null,
    @ColumnInfo(defaultValue = "0") val isPerson: Boolean = false,
    @ColumnInfo(defaultValue = "0") val hasExternalOwner: Boolean = false,
)

@Dao
interface CalendarDao {
    @Query("SELECT * FROM accounts ORDER BY label COLLATE NOCASE, key")
    fun accounts(): Flow<List<Account>>
    @Query("SELECT * FROM accounts WHERE `key` = :key")
    suspend fun account(key: String): Account?
    @Insert suspend fun insert(row: Account)
    @Query("UPDATE accounts SET grantedScopes = :scopes WHERE `key` = :key AND msalId IS :identity AND grantedScopes IS NOT :scopes")
    suspend fun recordScopes(key: String, identity: String?, scopes: String)
    @Update suspend fun update(row: Account)
    @Delete suspend fun delete(row: Account)

    @Query("SELECT * FROM calendars WHERE canEdit ORDER BY accountKey, isDefault DESC, name COLLATE NOCASE, id")
    fun writableCalendars(): Flow<List<CalendarRow>>
    @Query("SELECT * FROM calendars ORDER BY accountKey, isDefault DESC, name COLLATE NOCASE, id")
    fun allCalendars(): Flow<List<CalendarRow>>
    @Query("SELECT * FROM calendars WHERE selected")
    fun selectedCalendars(): Flow<List<CalendarRow>>
    @Query("SELECT * FROM calendars WHERE accountKey = :key ORDER BY isDefault DESC, name COLLATE NOCASE, id")
    fun calendars(key: String): Flow<List<CalendarRow>>
    @Query("SELECT * FROM calendars WHERE accountKey = :key")
    suspend fun snapshot(key: String): List<CalendarRow>
    @Query("DELETE FROM calendars WHERE accountKey = :key")
    suspend fun clear(key: String)
    @Delete suspend fun deleteCalendars(rows: List<CalendarRow>)
    @Upsert suspend fun insertCalendars(rows: List<CalendarRow>)
    @Query("SELECT EXISTS(SELECT 1 FROM calendars WHERE accountKey=:key AND id=:id AND selected)")
    suspend fun isSelected(key: String, id: String): Boolean
    @Query("UPDATE calendars SET selected = :selected WHERE accountKey = :key AND id = :id")
    suspend fun select(key: String, id: String, selected: Boolean)
    @Query("SELECT EXISTS(SELECT 1 FROM accounts WHERE `key` != :key AND msalId = :id)")
    suspend fun hasOtherBinding(key: String, id: String): Boolean
}

@Database(entities = [Account::class, CalendarRow::class, Event::class, SyncState::class, CalendarColumn::class, ColumnMember::class],
    version = 8, autoMigrations = [AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8)], exportSchema = true)
abstract class CalendarDatabase : RoomDatabase() {
    abstract fun columns(): ColumnDao
    abstract fun events(): EventDao
    abstract fun dao(): CalendarDao
}
