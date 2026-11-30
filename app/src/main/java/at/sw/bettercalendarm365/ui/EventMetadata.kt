package at.sw.bettercalendarm365.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.Event
import at.sw.bettercalendarm365.data.seriesChoice
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.serialization.json.*

internal fun recurrenceSummary(raw: String?, resources: Resources): String? {
    if (raw == null) return null
    val recurrence = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    val pattern = recurrence["pattern"] as? JsonObject ?: return null
    fun JsonObject.value(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    val (single, multiple) = when (pattern.value("type")) {
        "daily" -> R.string.daily to R.string.repeat_days
        "weekly" -> R.string.weekly to R.string.repeat_weeks
        "absoluteMonthly", "relativeMonthly" -> R.string.monthly to R.string.repeat_months
        "absoluteYearly", "relativeYearly" -> R.string.yearly to R.string.repeat_years
        else -> return null
    }
    val locale = resources.configuration.locales[0]
    val interval = pattern.value("interval")?.toIntOrNull() ?: 1
    val parts = mutableListOf(if (interval > 1) resources.getString(multiple, interval) else resources.getString(single))
    if (single == R.string.weekly) {
        val days = (pattern["daysOfWeek"] as? JsonArray).orEmpty().mapNotNull { day ->
            DayOfWeek.entries.find { it.name.equals((day as? JsonPrimitive)?.contentOrNull, true) }
                ?.getDisplayName(TextStyle.SHORT, locale)
        }
        if (days.isNotEmpty()) parts.add(days.joinToString(", "))
    }
    val range = recurrence["range"] as? JsonObject
    when (range?.value("type")) {
        "endDate" -> runCatching { LocalDate.parse(range.value("endDate")) }.getOrNull()?.let {
            parts.add(resources.getString(R.string.agenda_until, dateLabel(it, locale)))
        }
        "numbered" -> range.value("numberOfOccurrences")?.toIntOrNull()?.let {
            parts.add(resources.getQuantityString(R.plurals.detail_occurrences, it, it))
        }
    }
    return parts.joinToString(" · ")
}

internal fun reminderLabel(minutes: Int?, resources: Resources): String = when {
    minutes == null || minutes < 0 -> resources.getString(R.string.none)
    minutes == 0 -> resources.getString(R.string.at_start)
    else -> resources.getQuantityString(R.plurals.detail_minutes_before, minutes, minutes)
}

@Composable internal fun EventMetadata(event: Event) {
    val resources = LocalResources.current
    val categories = remember(event.categories) { Json.decodeFromString<List<String>>(event.categories).filter(String::isNotBlank).distinct() }
    if (categories.isNotEmpty()) Column {
        Text(stringResource(R.string.categories), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            categories.forEach {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(it, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MetadataLine(stringResource(R.string.reminder), reminderLabel(event.reminder, resources))
        val status = when (event.showAs) {
            "free" -> R.string.free_label
            "tentative" -> R.string.tentative_event
            "busy" -> R.string.detail_busy
            "oof" -> R.string.oof_label
            "workingElsewhere" -> R.string.detail_elsewhere
            else -> null
        }
        if (status != null) MetadataLine(stringResource(R.string.show_as), stringResource(status))
        if (event.sensitivity in setOf("private", "confidential"))
            MetadataLine(stringResource(R.string.sensitivity), stringResource(if (event.sensitivity == "private") R.string.private_label else R.string.confidential_label))
        if (event.seriesChoice() || event.type == "seriesMaster" || event.recurrence != null) {
            Text(listOfNotNull(stringResource(R.string.series_event), recurrenceSummary(event.recurrence, resources)).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable private fun MetadataLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
