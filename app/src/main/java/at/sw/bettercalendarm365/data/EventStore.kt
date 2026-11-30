package at.sw.bettercalendarm365.data

import androidx.room.*
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import java.text.Normalizer
import java.time.*
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

@Serializable
data class Attendee(val name: String, val address: String, val type: String, val response: String) : java.io.Serializable

@Entity(tableName = "events", primaryKeys = ["accountId", "calendarId", "eventId"],
    foreignKeys = [ForeignKey(entity = CalendarRow::class, parentColumns = ["accountKey", "id"],
        childColumns = ["accountId", "calendarId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("accountId", "calendarId", "startUtcMillis")])
data class Event(
    val accountId: String, val calendarId: String, val eventId: String,
    val startUtcMillis: Long, val endUtcMillis: Long,
    val subject: String = "", val seriesMasterId: String? = null, val type: String? = null,
    val isAllDay: Boolean = false, val allDayStartDate: String? = null, val allDayEndDate: String? = null,
    val location: String = "", val organizerName: String = "", val organizerAddress: String = "",
    val attendees: String = "[]", val responseStatus: String = "", val showAs: String = "",
    val sensitivity: String = "", val isCancelled: Boolean = false, val isOnlineMeeting: Boolean = false,
    val joinUrl: String? = null, val webLink: String? = null, val categories: String = "[]",
    val bodyText: String = "", val lastModified: String? = null, val changeKey: String? = null,
    val searchText: String = "", val bodySearchText: String = "",
    val isOrganizer: Boolean? = null, val reminder: Int? = null, val recurrence: String? = null,
    @ColumnInfo(defaultValue = "0") val hasMeetingLink: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isFreeBusy: Boolean = false,
    val iCalUId: String? = null,
) : java.io.Serializable {
    fun forCache(): Event {
        if (bodyText.length <= 20_000) return this
        val preview = bodyText.take(20_000)
        return copy(bodyText = preview, bodySearchText = EventSearch.normalize(preview))
    }

    fun sameId(other: Event) = accountId == other.accountId && calendarId == other.calendarId && eventId == other.eventId
    fun start(zone: ZoneId): ZonedDateTime = allDayStartDate?.let { LocalDate.parse(it).atStartOfDay(zone) }
        ?: Instant.ofEpochMilli(startUtcMillis).atZone(zone)
    fun end(zone: ZoneId): ZonedDateTime = allDayEndDate?.let { LocalDate.parse(it).atStartOfDay(zone) }
        ?: Instant.ofEpochMilli(endUtcMillis).atZone(zone)
}

@Entity(tableName = "sync_state", primaryKeys = ["accountId", "calendarId"],
    foreignKeys = [ForeignKey(entity = CalendarRow::class, parentColumns = ["accountKey", "id"],
        childColumns = ["accountId", "calendarId"], onDelete = ForeignKey.CASCADE)])
data class SyncState(val accountId: String, val calendarId: String, val windowStart: String? = null,
    val windowEnd: String? = null, val lastSyncAt: Long? = null, val lastFullSyncAt: Long? = null,
    val lastError: String? = null, @ColumnInfo(defaultValue = "0") val freeBusyUnavailable: Boolean = false) {
    fun covers(day: LocalDate) = windowStart != null && windowEnd != null &&
        day >= LocalDate.parse(windowStart) && day < LocalDate.parse(windowEnd)
}

data class Entry(@Embedded val event: Event, val calendarName: String, val color: String?, val accountLabel: String) : java.io.Serializable

data class DateWindow(val first: LocalDate, val until: LocalDate, val zone: ZoneId) {
    val start: Instant get() = first.atStartOfDay(zone).toInstant()
    val end: Instant get() = until.atStartOfDay(zone).toInstant()

    companion object {
        fun full(today: LocalDate, zone: ZoneId, years: Long = 1) =
            DateWindow(today.minusYears(years), today.plusYears(years).plusDays(1), zone)
        fun near(today: LocalDate, zone: ZoneId) = DateWindow(today.minusDays(7), today.plusDays(61), zone)
    }
}

object EventSearch {
    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("[\\s\\p{Z}]+")
    fun normalize(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(marks, "").replace("ß", "ss")
    fun normalizedWords(query: String) = normalize(query).split(spaces).filter(String::isNotBlank)
    const val MAX_QUERY_LENGTH = 200
    fun tokens(query: String): List<String> {
        val bounded = query.take(MAX_QUERY_LENGTH).trim()
        if (bounded.length < 2) return emptyList()
        return normalizedWords(bounded).take(10).distinct()
    }
    fun matches(e: Event, tokens: List<String>, body: Boolean) = !e.isFreeBusy && tokens.isNotEmpty() && tokens.all {
        it in e.searchText || (body && it in e.bodySearchText)
    }
    fun escape(token: String) = token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

private const val OVERLAP = """
 ((isAllDay AND allDayStartDate < :until AND allDayEndDate > :first)
 OR (NOT isAllDay AND startUtcMillis < :end AND
 (endUtcMillis > :start OR (startUtcMillis = endUtcMillis AND startUtcMillis >= :start))))
"""
private const val SELECTED = """ FROM events e JOIN calendars c ON c.accountKey=e.accountId AND c.id=e.calendarId
 JOIN accounts a ON a.key=e.accountId WHERE c.selected AND """

private const val ENTRIES = "SELECT e.*, c.name AS calendarName, c.color, a.label AS accountLabel" + SELECTED

data class ReminderRow(
    val accountId: String, val calendarId: String, val eventId: String,
    val startUtcMillis: Long, val endUtcMillis: Long, val reminder: Int,
    val isAllDay: Boolean, val allDayStartDate: String?, val allDayEndDate: String?,
    val subject: String, val location: String, val joinUrl: String?, val calendarName: String, val iCalUId: String?,
) {
    fun entry() = Entry(Event(accountId, calendarId, eventId, startUtcMillis, endUtcMillis,
        subject = subject, iCalUId = iCalUId, location = location, joinUrl = joinUrl, reminder = reminder,
        isAllDay = isAllDay, allDayStartDate = allDayStartDate, allDayEndDate = allDayEndDate), calendarName, null, "")
}

data class EventContacts(val organizerName: String, val organizerAddress: String, val attendees: String)

data class CacheStats(val events: Int, val calendars: Int, val windowStart: String?, val windowEnd: String?, val lastFullSyncAt: Long?)

@Dao
interface EventDao {
    @Query("""SELECT (SELECT COUNT(*) FROM events) AS events, (SELECT COUNT(*) FROM calendars) AS calendars,
        MIN(windowStart) AS windowStart, MAX(windowEnd) AS windowEnd, MAX(lastFullSyncAt) AS lastFullSyncAt FROM sync_state""")
    fun cacheStats(): Flow<CacheStats>
    @Query("DELETE FROM sync_state") suspend fun resetAllWindows()
    @Query("DELETE FROM events") suspend fun clearAllEvents()

    @Query("SELECT calendarId FROM events WHERE accountId=:account GROUP BY calendarId HAVING MIN(isFreeBusy)=1")
    fun freeBusyCalendars(account: String): Flow<List<String>>
    @Query("SELECT organizerName, organizerAddress, attendees FROM events WHERE accountId=:account AND NOT isFreeBusy")
    fun contacts(account: String): Flow<List<EventContacts>>
    @Query("DELETE FROM events WHERE accountId=:key AND calendarId=:calendar AND (eventId=:id OR seriesMasterId=:id)")
    suspend fun removeEvent(key: String, calendar: String, id: String)

    // Pick the calendar before applying the alarm horizon. Copies may have different reminder offsets.
    @Query("""WITH eligible AS (
        SELECT accountId, calendarId, eventId, startUtcMillis, endUtcMillis, reminder, isAllDay,
            allDayStartDate, allDayEndDate, subject, location, joinUrl, c.name AS calendarName,
            iCalUId, c.hasExternalOwner, c.isDefault, trim(coalesce(c.ownerAddress,'')) != '' AS knownOwner
        """ + SELECTED + """NOT c.isPerson AND NOT e.isFreeBusy AND (c.canEdit OR (NOT c.hasExternalOwner AND
            (c.isDefault OR trim(coalesce(c.ownerAddress,'')) != ''))) AND reminder >= 0
            AND NOT isCancelled AND responseStatus != 'declined'
            AND ((isAllDay AND allDayEndDate > :today) OR (NOT isAllDay AND
                (endUtcMillis > :now OR (startUtcMillis = endUtcMillis AND reminder = 0 AND startUtcMillis >= :graceStart))))
        ), ranked AS (
            SELECT *, dense_rank() OVER (PARTITION BY iCalUId
                ORDER BY hasExternalOwner, isDefault DESC, knownOwner DESC, accountId, calendarId) AS preference
            FROM eligible
        )
        SELECT accountId, calendarId, eventId, startUtcMillis, endUtcMillis, reminder, isAllDay,
            allDayStartDate, allDayEndDate, subject, location, joinUrl, calendarName, iCalUId
        FROM ranked WHERE (iCalUId IS NULL OR preference = 1) AND ((isAllDay AND allDayStartDate <=
            date((:horizon + reminder * 60000) / 1000, 'unixepoch', 'localtime'))
            OR (NOT isAllDay AND startUtcMillis - reminder * 60000 <= :horizon))""")
    suspend fun reminders(today: String, now: Long, horizon: Long, graceStart: Long): List<ReminderRow>

    @Query(ENTRIES + "e.accountId=:account AND e.calendarId=:calendar AND e.eventId=:event")
    fun detail(account: String, calendar: String, event: String): Flow<Entry?>

    // The widget uses the device zone. Limit before materializing event bodies and attendees.
    @Query(ENTRIES + "NOT e.isFreeBusy AND " + OVERLAP + " ORDER BY max(:first, CASE WHEN isAllDay THEN allDayStartDate ELSE " +
        "date(startUtcMillis / 1000.0, 'unixepoch', 'localtime') END), isAllDay DESC, startUtcMillis, subject, " +
        "accountId, calendarId, eventId LIMIT :limit")
    fun agenda(first: String, until: String, start: Long, end: Long, limit: Int): Flow<List<Entry>>

    @Upsert suspend fun put(rows: List<Event>)
    @Upsert suspend fun save(state: SyncState)
    @Query("SELECT * FROM sync_state") fun states(): Flow<List<SyncState>>
    @Query("SELECT * FROM sync_state WHERE accountId=:key AND calendarId=:id")
    suspend fun state(key: String, id: String): SyncState?
    @Query("DELETE FROM sync_state WHERE accountId=:key AND calendarId=:id")
    suspend fun reset(key: String, id: String)
    @Query("DELETE FROM events WHERE accountId=:key AND calendarId=:id")
    suspend fun clear(key: String, id: String)
    @Query("DELETE FROM events WHERE accountId=:key AND calendarId=:id AND " + OVERLAP)
    suspend fun deleteRange(key: String, id: String, first: String, until: String, start: Long, end: Long)
    @Query("DELETE FROM events WHERE accountId=:key AND calendarId=:id AND NOT " + OVERLAP)
    suspend fun trim(key: String, id: String, first: String, until: String, start: Long, end: Long)
    @Query(ENTRIES + OVERLAP + " ORDER BY startUtcMillis, eventId")
    fun range(first: String, until: String, start: Long, end: Long): Flow<List<Entry>>
    @Query("SELECT * FROM events WHERE accountId=:key AND calendarId=:id AND " + OVERLAP)
    suspend fun ownRange(key: String, id: String, first: String, until: String, start: Long, end: Long): List<Event>
    @RawQuery(observedEntities = [Event::class, CalendarRow::class, Account::class])
    fun query(query: SupportSQLiteQuery): Flow<List<Entry>>
}

fun EventDao.entries(w: DateWindow) = range(w.first.toString(), w.until.toString(), w.start.toEpochMilli(), w.end.toEpochMilli())

// Sorting uses the viewing zone: floating midnight and a timed event can have
// a different order on a device west of UTC than their stored Graph instants.
fun orderedResults(rows: List<Entry>, now: ZonedDateTime): List<Entry> {
    val (future, past) = rows.partition { it.event.end(now.zone) > now }
    val start = compareBy<Entry> { it.event.start(now.zone).toInstant() }
    val stable = compareBy<Entry> { it.event.accountId }.thenBy { it.event.calendarId }.thenBy { it.event.eventId }
    return future.sortedWith(start.then(stable)) + past.sortedWith(start.reversed().then(stable))
}

fun EventDao.search(query: String, body: Boolean, window: DateWindow, now: Instant): Flow<List<Entry>> {
    val tokens = EventSearch.tokens(query)
    val fields = if (body) listOf("searchText", "bodySearchText") else listOf("searchText")
    val args = mutableListOf<Any>(window.until.toString(), window.first.toString(), window.end.toEpochMilli(),
        window.start.toEpochMilli(), window.start.toEpochMilli())
    val overlap = OVERLAP.replace(Regex(":\\w+"), "?")
    val conditions = tokens.map { token ->
        fields.joinToString(" OR ", "(", ")") {
            args.add(EventSearch.escape(token))
            "$it LIKE '%' || ? || '%' ESCAPE '\\'"
        }
    }
    val filter = conditions.joinToString(" AND ").ifEmpty { "0" }
    return query(SimpleSQLiteQuery("$ENTRIES $overlap AND NOT e.isFreeBusy AND $filter", args.toTypedArray())).map {
        orderedResults(it, now.atZone(window.zone))
    }
}
