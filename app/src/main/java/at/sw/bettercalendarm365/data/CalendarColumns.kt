package at.sw.bettercalendarm365.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "calendar_columns")
data class CalendarColumn(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val position: Int)

@Entity(tableName = "column_calendars", primaryKeys = ["columnId", "accountKey", "calendarId"],
    foreignKeys = [
        ForeignKey(entity = CalendarColumn::class, parentColumns = ["id"], childColumns = ["columnId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Account::class, parentColumns = ["key"],
            childColumns = ["accountKey"], onDelete = ForeignKey.CASCADE)
    ], indices = [Index("accountKey", "calendarId")])
data class ColumnMember(val columnId: Long, val accountKey: String, val calendarId: String)

data class ColumnSelection(@Embedded val column: CalendarColumn,
    @Relation(parentColumn = "id", entityColumn = "columnId") val members: List<ColumnMember>) {
    val keys get() = members.map { it.accountKey to it.calendarId }.toSet()
}

fun columnKeys(columns: List<ColumnSelection>, active: Long?, selected: Set<Pair<String, String>>): Set<Pair<String, String>> {
    val current = columns.find { it.column.id == active } ?: return selected
    return current.keys.intersect(selected)
}

@Dao
abstract class ColumnDao {
    @Transaction @Query("SELECT * FROM calendar_columns ORDER BY position, id")
    abstract fun columns(): Flow<List<ColumnSelection>>
    @Query("SELECT * FROM calendar_columns ORDER BY position, id")
    protected abstract suspend fun ordered(): List<CalendarColumn>
    @Insert protected abstract suspend fun insert(column: CalendarColumn): Long
    @Update protected abstract suspend fun update(column: CalendarColumn)
    @Query("UPDATE calendar_columns SET name=:name WHERE id=:id")
    abstract suspend fun rename(id: Long, name: String)
    @Query("SELECT EXISTS(SELECT 1 FROM calendar_columns WHERE id=:id)")
    abstract suspend fun exists(id: Long): Boolean
    @Query("SELECT EXISTS(SELECT 1 FROM column_calendars WHERE accountKey=:account AND calendarId=:calendar)")
    abstract suspend fun hasMembership(account: String, calendar: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun include(member: ColumnMember)
    @Delete abstract suspend fun exclude(member: ColumnMember)
    @Query("""DELETE FROM column_calendars WHERE columnId=:id AND accountKey=:account AND calendarId=:calendar
        AND (SELECT count(*) FROM calendar_columns)=1""")
    abstract suspend fun excludeFromSoleColumn(id: Long, account: String, calendar: String)
    @Insert protected abstract suspend fun insertMembers(rows: List<ColumnMember>)
    @Query("""INSERT INTO column_calendars(columnId, accountKey, calendarId)
        SELECT id, :account, :calendar FROM calendar_columns
        WHERE NOT EXISTS (SELECT 1 FROM column_calendars WHERE accountKey=:account AND calendarId=:calendar)
        ORDER BY CASE WHEN id IN (:hidden) THEN 1 ELSE 0 END, position, id LIMIT 1""")
    abstract suspend fun assignIfUnfiled(account: String, calendar: String, hidden: Set<Long>)
    @Query("DELETE FROM column_calendars WHERE accountKey=:account AND calendarId=:calendar")
    abstract suspend fun forgetCalendar(account: String, calendar: String)
    @Query("""DELETE FROM column_calendars WHERE columnId=:id AND EXISTS
        (SELECT 1 FROM calendars c WHERE c.accountKey=column_calendars.accountKey AND c.id=column_calendars.calendarId)""") protected abstract suspend fun clearMembers(id: Long)
    @Query("DELETE FROM calendar_columns WHERE id=:id") abstract suspend fun delete(id: Long)
    @Query("SELECT * FROM calendars") protected abstract suspend fun calendars(): List<CalendarRow>

    @Transaction
    open suspend fun create(name: String, defaultName: String, soleDefault: Long? = null): Long {
        val existing = ordered()
        val first = when {
            existing.isEmpty() -> insert(CalendarColumn(name = defaultName, position = 0))
            soleDefault != null && existing.singleOrNull()?.id == soleDefault -> soleDefault.also { clearMembers(it) }
            else -> null
        }
        if (first != null) {
            insertMembers(calendars().filter { it.selected }.map { ColumnMember(first, it.accountKey, it.id) })
        }
        return insert(CalendarColumn(name = name.trim(), position = (existing.maxOfOrNull { it.position } ?: 0) + 1))
    }

    @Transaction
    open suspend fun save(id: Long?, name: String, keys: Set<Pair<String, String>>, defaultName: String) {
        require(name.isNotBlank())
        val existing = ordered()
        val calendars = calendars()
        val available = calendars.map { it.accountKey to it.id }.toSet()
        suspend fun assign(columnId: Long, members: Set<Pair<String, String>>) =
            insertMembers(members.map { ColumnMember(columnId, it.first, it.second) })
        val columnId = if (id == null) {
            create(name, defaultName)
        } else {
            val column = existing.find { it.id == id }
            if (column == null) {
                // Editing the implicit first column materializes it.
                if (id != 0L || existing.isNotEmpty()) return
                insert(CalendarColumn(name = name.trim(), position = 0))
            } else {
                update(column.copy(name = name.trim()))
                clearMembers(id)
                id
            }
        }
        assign(columnId, keys.intersect(available))
    }

    @Transaction
    open suspend fun move(id: Long, delta: Int) {
        val ordered = ordered()
        val index = ordered.indexOfFirst { it.id == id }
        if (index < 0) return
        val other = ordered.getOrNull(index + delta) ?: return
        update(ordered[index].copy(position = other.position))
        update(other.copy(position = ordered[index].position))
    }
}
