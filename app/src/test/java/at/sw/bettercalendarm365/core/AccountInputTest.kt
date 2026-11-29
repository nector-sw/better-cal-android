package at.sw.bettercalendarm365.core

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class AccountInputTest {
    @Test fun validatesCompleteFields() {
        val id = UUID.randomUUID().toString()
        for (tenant in listOf(id, " lab.example ", "sub.test-1.example")) {
            assertTrue(AccountInput("Work", id.uppercase(), tenant).valid)
        }
        for (tenant in listOf("", "common", "organizations", "https://lab.example", "a..example",
            "-one.example", "one-.example", "name.example/path", "name.example?x", "127.0.0.1",
            "a".repeat(64) + ".example")) assertFalse(tenant, validTenant(tenant))
        for (client in listOf("", "1-1-1-1-1", id.dropLast(1), "{$id}")) assertFalse(client, validClientId(client))
        assertFalse(AccountInput("  ", id, id).valid)
    }

    @Test fun expiryUsesLocalDateAnd24HourClock() {
        val instant = Instant.parse("2026-12-31T23:30:00Z").toEpochMilli()
        val at = formatExpiry(instant, Locale.GERMANY, ZoneId.of("Europe/Vienna"))
        assertTrue(at, at.endsWith("00:30"))
        assertTrue(at, at.startsWith("01.01."))
        assertTrue(formatExpiry(instant, Locale.US, ZoneId.of("UTC")).endsWith("23:30"))
    }
}
