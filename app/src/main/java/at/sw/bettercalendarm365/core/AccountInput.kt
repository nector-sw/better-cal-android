package at.sw.bettercalendarm365.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private val guid = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private val domainLabel = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
fun validClientId(value: String) = guid.matches(value.trim())

fun validTenant(value: String): Boolean {
    val tenant = value.trim()
    val labels = tenant.split('.')
    return guid.matches(tenant) || (tenant.length <= 253 && labels.size >= 2 &&
        labels.last().any { it.isLetter() } && labels.all(domainLabel::matches))
}

data class AccountInput(val label: String, val clientId: String, val tenant: String) {
    val valid get() = label.isNotBlank() && validClientId(clientId) && validTenant(tenant)
}

fun formatExpiry(millis: Long, locale: Locale, zone: ZoneId): String {
    val local = Instant.ofEpochMilli(millis).atZone(zone)
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale)
    return "${local.format(date)} ${local.format(DateTimeFormatter.ofPattern("HH:mm", locale))}"
}
