package at.sw.bettercalendarm365.graph

import at.sw.bettercalendarm365.data.*
import kotlinx.serialization.json.*
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

@Serializable
data class GraphUser(val id: String, val userPrincipalName: String, val displayName: String? = null, val mail: String? = null)

@Serializable
data class Owner(val name: String? = null, val address: String? = null)

@Serializable
data class GraphCalendar(
    val id: String,
    val name: String,
    val color: String? = null,
    val hexColor: String? = null,
    val canEdit: Boolean = false,
    val isDefaultCalendar: Boolean = false,
    val owner: Owner? = null,
    @kotlinx.serialization.Transient val groupId: String? = null,
)

@Serializable
private data class Page<T>(val value: List<T>, @SerialName("@odata.nextLink") val next: String? = null)

@Serializable
private data class CalendarGroup(val id: String)

private val secondsPattern = Regex("[0-9]+")

private class RetryBudget {
    private var remainingMs = 30_000L

    fun nextWait(failure: IOException, header: String?, attempt: Int): Long {
        val wait = retryDelay(header, attempt)
        if (attempt == 3 || wait > remainingMs) throw failure
        remainingMs -= wait
        return wait
    }
}

class GraphFailure(val status: Int, val claims: String? = null, detail: String? = null, val errorCode: String? = null) :
    IOException(listOfNotNull("Graph HTTP $status", detail).joinToString(" · "))

interface CalendarService {
    suspend fun event(token: String, calendar: CalendarRow, id: String): Event
    suspend fun mutate(token: String, calendar: CalendarRow, write: EventWrite): Event?
    suspend fun findCreation(token: String, calendar: CalendarRow, transaction: String, window: ClosedRange<Instant>): Event?
    suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow, allowSchedule: Boolean = true,
        include: (Event) -> Boolean = { true }): List<Event>
    suspend fun getSchedule(token: String, addresses: List<String>, from: Instant, until: Instant): List<PersonSchedule>
    suspend fun me(token: String): GraphUser
    suspend fun calendars(token: String): List<GraphCalendar>
}

class GraphClient(
    private val base: HttpUrl = "https://graph.microsoft.com/v1.0/".toHttpUrl(),
    http: OkHttpClient = OkHttpClient(),
    private val statusLabel: (String) -> String = { it },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : CalendarService {
    private val client = http.newBuilder()
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            // OkHttp parses numeric Retry-After on 503 as an Int and replays zero itself.
            val header = response.header("Retry-After")
            if (response.code == 503 && header != null && secondsPattern.matches(header)) {
                val seconds = header.toIntOrNull() ?: Int.MAX_VALUE
                val normalized = if (seconds == 0) "Thu, 01 Jan 1970 00:00:00 GMT" else seconds.toString()
                response.newBuilder().header("Retry-After", normalized).build()
            } else response
        }
        .build()
    private companion object { const val EVENT_PREFER = "outlook.timezone=\"UTC\", outlook.body-content-type=\"text\"" }
    private val json = Json { ignoreUnknownKeys = true }

    private fun endpoint(vararg segments: String, fields: String) = base.newBuilder().apply {
        segments.forEach { addPathSegment(it) }
        addQueryParameter("\$select", fields)
    }.build()

    override suspend fun me(token: String): GraphUser = json.decodeFromString(
        get(endpoint("me", fields = "displayName,mail,userPrincipalName,id"), token, RetryBudget())
    )

    override suspend fun calendars(token: String): List<GraphCalendar> {
        val fields = "id,name,color,hexColor,canEdit,owner,isDefaultCalendar"
        val budget = RetryBudget()
        val calendars = pages<GraphCalendar, GraphCalendar>(endpoint("me", "calendars", fields = fields), token, budget) { it }
        val groups = pages<CalendarGroup, String>(endpoint("me", "calendarGroups", fields = "id"), token, budget) { it.id }
        for (group in groups.distinct()) {
            val url = endpoint("me", "calendarGroups", group, "calendars", fields = fields)
            calendars.addAll(pages<GraphCalendar, GraphCalendar>(url, token, budget) { it.copy(groupId = group) })
        }
        return calendars.distinctBy { it.id }
    }

    override suspend fun calendarView(token: String, calendar: CalendarRow, window: DateWindow, allowSchedule: Boolean,
        include: (Event) -> Boolean): List<Event> {
        val url = calendarViewUrl(calendar, EVENT_FIELDS, window.start, window.end)
        try {
            return pages<JsonObject, Event>(url, token, RetryBudget(), events = true) {
                it.toEvent(calendar.accountKey, calendar.id).takeIf(include)
            }
        } catch (failure: GraphFailure) {
            if (!calendar.isPerson || (failure.status !in setOf(403, 404) && failure.errorCode != "ErrorAccessDenied")) throw failure
            if (!allowSchedule) return emptyList()
            return scheduleEvents(calendar, window, statusLabel) { from, until ->
                val schedule = try {
                    val addresses = listOf(calendar.personAddress)
                    parseSchedules(scheduleData(token, addresses, from, until), addresses, from, until,
                        requireAvailability = true)
                } catch (denied: GraphFailure) {
                    if (denied.status in setOf(403, 404)) throw FreeBusyUnavailable()
                    throw denied
                }
                schedule.singleOrNull()?.blocks ?: throw FreeBusyUnavailable()
            }.filter(include)
        }
    }

    private fun calendarPath(calendar: CalendarRow, includeCalendar: Boolean = true) = base.newBuilder().apply {
        if (calendar.isPerson) {
            val address = java.net.URLEncoder.encode(calendar.personAddress, "UTF-8").replace("%40", "@")
            addPathSegment("users")
            addEncodedPathSegment(address)
            if (includeCalendar) addPathSegment("calendar")
        } else {
            addPathSegment("me")
            if (includeCalendar) {
                calendar.groupId?.let { addPathSegment("calendarGroups"); addPathSegment(it) }
                addPathSegment("calendars")
                addPathSegment(calendar.id)
            }
        }
    }

    private fun calendarViewUrl(calendar: CalendarRow, fields: String, start: Instant, end: Instant) =
        calendarPath(calendar).addPathSegment("calendarView")
            .addQueryParameter("\$select", fields)
            .addQueryParameter("startDateTime", start.toString())
            .addQueryParameter("endDateTime", end.toString())
            .addQueryParameter("\$top", "250").build()

    private fun eventUrl(calendar: CalendarRow, id: String?, action: String? = null) =
        calendarPath(calendar, includeCalendar = action == null).apply {
            addPathSegment("events")
            id?.let { addPathSegment(it) }
            action?.let { addPathSegment(it) }
        }.build()

    override suspend fun event(token: String, calendar: CalendarRow, id: String): Event {
        val url = eventUrl(calendar, id).newBuilder().addQueryParameter("\$select", EVENT_FIELDS).build()
        return json.parseToJsonElement(get(url, token, RetryBudget(), events = true, originalBody = true)).jsonObject
            .toEvent(calendar.accountKey, calendar.id, fullBody = true)
    }

    override suspend fun findCreation(token: String, calendar: CalendarRow, transaction: String, window: ClosedRange<Instant>): Event? {
        val url = calendarViewUrl(calendar, "id,transactionId", window.start, window.endInclusive)
        val ids = pages<JsonObject, String>(url, token, RetryBudget(), firstMatch = true, maxPages = 4) {
            it["id"]?.jsonPrimitive?.content?.takeIf { _ -> it["transactionId"]?.jsonPrimitive?.content == transaction }
        }
        return ids.firstOrNull()?.let { event(token, calendar, it) }
    }

    override suspend fun mutate(token: String, calendar: CalendarRow, write: EventWrite): Event? {
        val request = Request.Builder().url(eventUrl(calendar, write.id, write.reply?.action))
            .header("Authorization", "Bearer $token").header("Prefer", EVENT_PREFER)
            .apply { write.changeKey?.let { header("If-Match", "W/\"$it\"") } }
            .method(write.method, write.body?.toString()?.toRequestBody("application/json".toMediaType())).build()
        val result = execute(request, RetryBudget(), writing = true)
        if (result.isBlank()) return null
        // A successful response can omit fields. Reconcile it through a
        // separate GET so an authentication challenge there cannot replay a write.
        return runCatching { json.parseToJsonElement(result).jsonObject.toEvent(calendar.accountKey, calendar.id) }.getOrNull()
    }

    override suspend fun getSchedule(token: String, addresses: List<String>, from: Instant, until: Instant): List<PersonSchedule> =
        parseSchedules(scheduleData(token, addresses, from, until), addresses, from, until)

    private suspend fun scheduleData(token: String, addresses: List<String>, from: Instant, until: Instant): String {
        val url = base.newBuilder().addPathSegments("me/calendar/getSchedule").build()
        return get(url, token, RetryBudget(), events = true, body = scheduleRequest(addresses, from, until))
    }

    private suspend inline fun <reified T, R : Any> pages(first: HttpUrl, token: String, budget: RetryBudget,
        events: Boolean = false, firstMatch: Boolean = false, maxPages: Int = Int.MAX_VALUE, transform: (T) -> R?): MutableList<R> {
        var url: HttpUrl? = first
        val seen = mutableSetOf<HttpUrl>()
        val result = mutableListOf<R>()
        while (url != null) {
            if (url.scheme != base.scheme || url.host != base.host || url.port != base.port ||
                !seen.add(url)) throw IOException("Invalid Graph pagination")
            if (seen.size > maxPages) throw IOException("Graph pagination limit reached")
            val page = json.decodeFromString<Page<T>>(get(url, token, budget, events))
            page.value.mapNotNullTo(result, transform)
            if (firstMatch && result.isNotEmpty()) return result
            url = page.next?.toHttpUrl()
        }
        return result
    }

    private suspend fun get(url: HttpUrl, token: String, budget: RetryBudget, events: Boolean = false, originalBody: Boolean = false, body: String? = null): String {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())) }
            .apply { if (events) header("Prefer", if (originalBody) "outlook.timezone=\"UTC\"" else EVENT_PREFER) }.build()
        return execute(request, budget, writing = false)
    }

    private suspend fun execute(request: Request, budget: RetryBudget, writing: Boolean): String {
        for (attempt in 0..3) {
            val response = try {
                client.newCall(request).readGraphResponse()
            } catch (e: IOException) {
                if (writing) throw e
                pause(budget.nextWait(e, null, attempt))
                continue
            }
            response.body?.let { return it }
            val failure = GraphFailure(response.code, response.claims, response.detail, response.errorCode)
            if (writing && response.code != 429) throw failure
            if (response.code !in setOf(429, 503, 504)) throw failure
            pause(budget.nextWait(failure, response.retryAfter, attempt))
        }
        error("Unreachable retry state")
    }
}

internal data class GraphResponse(val code: Int, val retryAfter: String?, val body: String?, val claims: String?, val detail: String? = null, val errorCode: String? = null)

internal suspend fun Call.readGraphResponse(): GraphResponse = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            continuation.resumeWith(runCatching {
                response.use {
                    val error = if (it.isSuccessful) null else runCatching {
                        Json.parseToJsonElement(it.peekBody(8192).string()).jsonObject["error"] as? JsonObject
                    }.getOrNull()
                    val code = (error?.get("code") as? JsonPrimitive)?.contentOrNull
                    val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull
                    GraphResponse(it.code, it.header("Retry-After"), if (it.isSuccessful) it.body.string() else null,
                        if (it.code == 401) decodeClaims(it.headers("WWW-Authenticate")) else null,
                        listOfNotNull(code, message).takeIf { parts -> parts.isNotEmpty() }?.joinToString(" · ")?.take(360), code)
                }
            })
        }
    })
}

internal fun retryDelay(header: String?, attempt: Int, now: Instant = Instant.now()): Long {
    if (header != null && secondsPattern.matches(header)) {
        val seconds = header.toLongOrNull() ?: Long.MAX_VALUE
        return seconds.coerceAtMost(Long.MAX_VALUE / 1000) * 1000
    }
    val date = header?.let {
        runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
    }
    return date?.let { Duration.between(now, it).toMillis().coerceAtLeast(0) } ?: (1000L shl attempt)
}
