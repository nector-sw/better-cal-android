package at.sw.bettercalendarm365.ui

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE")
class EventMetadataTest {
    @Test fun previewPreservesNotesAndFoldsFootersAndLongText() {
        for ((raw, preview) in listOf(
            "Planung in Microsoft Teams" to "Planung in Microsoft Teams",
            "Absatz 1\n\nAbsatz 2" to "Absatz 1\n\nAbsatz 2",
            "Thema\r\nDetails" to "Thema\nDetails",
            "Thema\r\n____________\r\nEinwahldaten" to "Thema",
            "Thema\nMicrosoft Teams Need help? Join the meeting now" to "Thema",
            "Microsoft Teams\nBenötigen Sie Hilfe?" to "",
            "x".repeat(601) to "x".repeat(600) + "…",
            (1..9).joinToString("\n") to (1..8).joinToString("\n") + "…"
        )) assertEquals(preview, bodyPreview(raw))
    }

    @Test fun webMailAndTelephoneKeepSeparateClickableRanges() {
        val text = "https://meet.example/path, desk@lab.example und +1 202 555 0142."
        val links = bodyLinks(text)
        assertEquals(listOf("https", "mailto", "tel"), links.sortedBy { it.start }.map { it.uri.scheme })
        assertEquals(listOf("https://meet.example/path", "desk@lab.example", "+1 202 555 0142"),
            links.sortedBy { it.start }.map { text.substring(it.start, it.end) })
    }

    @Test fun recurrenceAndReminderRespectTheUiLocale() {
        val res = RuntimeEnvironment.getApplication().resources
        for ((minutes, label) in listOf(null to "Keine", 0 to "Bei Beginn", 1 to "1 Minute vorher", 15 to "15 Minuten vorher"))
            assertEquals(label, reminderLabel(minutes, res))
        val pattern = """{"type":"weekly","interval":2,"daysOfWeek":["monday","thursday"]}"""
        val rule = """{"pattern":$pattern,"range":{"type":"numbered","numberOfOccurrences":5}}"""
        val summary = recurrenceSummary(rule, res)!!
        assertTrue(summary, summary.startsWith("Alle 2 Wochen") && "Mo" in summary && "Do" in summary && summary.endsWith("5 Termine"))
        assertEquals("Monatlich", recurrenceSummary("""{"pattern":{"type":"relativeMonthly"}}""", res))
        for (invalid in listOf(null, "{}", "[]", "broken")) assertNull(recurrenceSummary(invalid, res))
    }
}
