package at.sw.bettercalendarm365.graph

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
)

@Serializable
private data class Page<T>(val value: List<T>, @SerialName("@odata.nextLink") val next: String? = null)

@Serializable
private data class CalendarGroup(val id: String)

private val secondsPattern = Regex("[0-9]+")

private class RetryBudget {
    private var remainingMs = 30_000L

    fun nextWait(status: Int, header: String?, attempt: Int): Long {
        if (status !in setOf(429, 503, 504) || attempt == 3) throw GraphFailure(status)
        val wait = retryDelay(header, attempt)
        if (wait > remainingMs) throw GraphFailure(status)
        remainingMs -= wait
        return wait
    }
}

class GraphFailure(val status: Int) : IOException("Graph HTTP $status")

interface CalendarService {
    suspend fun me(token: String): GraphUser
    suspend fun calendars(token: String): List<GraphCalendar>
}

class GraphClient(
    private val base: HttpUrl = "https://graph.microsoft.com/v1.0/".toHttpUrl(),
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : CalendarService {
    private val client = OkHttpClient.Builder()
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
        val calendars = pages<GraphCalendar>(endpoint("me", "calendars", fields = fields), token, budget)
        val groups = pages<CalendarGroup>(endpoint("me", "calendarGroups", fields = "id"), token, budget)
        for (group in groups.distinctBy { it.id }) {
            val url = endpoint("me", "calendarGroups", group.id, "calendars", fields = fields)
            calendars.addAll(pages<GraphCalendar>(url, token, budget))
        }
        return calendars.distinctBy { it.id }
    }

    private suspend inline fun <reified T> pages(first: HttpUrl, token: String, budget: RetryBudget): MutableList<T> {
        var url: HttpUrl? = first
        val seen = mutableSetOf<HttpUrl>()
        val result = mutableListOf<T>()
        while (url != null) {
            if (url.scheme != base.scheme || url.host != base.host || url.port != base.port ||
                !seen.add(url)) throw IOException("Invalid Graph pagination")
            val page = json.decodeFromString<Page<T>>(get(url, token, budget))
            result.addAll(page.value)
            url = page.next?.toHttpUrl()
        }
        return result
    }

    private suspend fun get(url: HttpUrl, token: String, budget: RetryBudget): String {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        for (attempt in 0..3) {
            val response = client.newCall(request).readGraphResponse()
            response.body?.let { return it }
            pause(budget.nextWait(response.code, response.retryAfter, attempt))
        }
        error("Unreachable retry state")
    }
}

internal data class GraphResponse(val code: Int, val retryAfter: String?, val body: String?)

internal suspend fun Call.readGraphResponse(): GraphResponse = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            continuation.resumeWith(runCatching {
                response.use {
                    GraphResponse(it.code, it.header("Retry-After"), if (it.isSuccessful) it.body.string() else null)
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
