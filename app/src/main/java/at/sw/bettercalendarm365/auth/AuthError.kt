package at.sw.bettercalendarm365.auth

import com.microsoft.identity.client.exception.MsalException

private val guid = Regex("""(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}""")
private val code = Regex("""\bAADSTS\d+\b""")
private val metadata = Regex("""(?i)\s*\b(?:trace[ _-]?id\b|correlation[ _-]?id\b|timestamp\b|bearer\s+|(?:(?:access|refresh|id)[ _-]?token|client[ _-]?(?:secret|assertion)|authorization|token)\s*[:=])""")

internal fun authError(failure: MsalException): String {
    val label = failure.errorCode.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,64}")) } ?: "msal_error"
    val message = failure.message.orEmpty()
    val match = code.find(message)
    val description = match?.let {
        val tail = message.substring(it.range.last + 1).trimStart(' ', ':')
        val sentence = metadata.split(tail, limit = 2).first().lineSequence().firstOrNull().orEmpty()
            .split(Regex("""(?<=\.)\s|\\[rn]|["{}]"""), limit = 2).first()
            .replace(Regex("""[A-Za-z0-9_+/=.-]{48,}"""), "…").trim().take(240)
        listOf(it.value, sentence).filter(String::isNotBlank).joinToString(" ")
    }
    val correlation = failure.correlationId?.takeIf(guid::matches) ?:
        Regex("""(?i)correlation[ _-]?id\s*[:=]\s*(""" + guid.pattern.removePrefix("(?i)") + ")")
            .find(message)?.groupValues?.get(1)
    return listOfNotNull(label, description, correlation?.let { "Correlation ID $it" }).joinToString(" · ")
}
