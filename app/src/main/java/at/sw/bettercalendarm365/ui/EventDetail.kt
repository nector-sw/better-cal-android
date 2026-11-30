package at.sw.bettercalendarm365.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.ZoneId
import java.time.format.FormatStyle
import kotlinx.serialization.json.Json

@Composable private fun response(raw: String) = stringResource(when (raw) {
    "accepted" -> R.string.accepted
    "declined" -> R.string.declined
    "organizer" -> R.string.organizer
    "tentativelyAccepted" -> R.string.tentative
    else -> R.string.no_response
})

internal fun eventWhenText(event: Event, zone: ZoneId, locale: java.util.Locale): String {
    val from = event.start(zone)
    val to = event.end(zone)
    // All-day ends are exclusive; a timed event ending at midnight right after its start day
    // stays on that day, while longer timed events show their real end date.
    val last = when {
        event.isAllDay -> maxOf(from.toLocalDate(), to.minusNanos(1).toLocalDate())
        to.toLocalTime() == java.time.LocalTime.MIDNIGHT && to.toLocalDate() == from.toLocalDate().plusDays(1) -> from.toLocalDate()
        else -> maxOf(from.toLocalDate(), to.toLocalDate())
    }
    return buildString {
        append(dateLabel(from.toLocalDate(), locale, FormatStyle.LONG))
        if (!event.isAllDay) append(" · " + from.format(hourFormat))
        if (last != from.toLocalDate()) append(" – " + dateLabel(last, locale, FormatStyle.LONG))
        if (!event.isAllDay) append(" – " + to.format(hourFormat))
    }
}

@Composable internal fun EventDetail(row: Entry, zone: ZoneId, actions: @Composable () -> Unit = {}, back: () -> Unit) {
    val event = row.event
    val locale = LocalConfiguration.current.locales[0]
    val whenText = eventWhenText(event, zone, locale)
    Column(Modifier.fillMaxSize()) {
        PageHeader(R.string.event_detail, back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.width(4.dp).height(20.dp).background(tint(row.color)))
                Text(row.calendarName + " · " + row.accountLabel, style = MaterialTheme.typography.labelLarge)
            }
            Text(title(event), style = MaterialTheme.typography.headlineMedium)
            Text(if (event.isAllDay) whenText + " · " + stringResource(R.string.all_day) else whenText)
            if (event.location.isNotBlank()) DetailField(R.string.location, event.location)
            val organizer = listOf(event.organizerName, event.organizerAddress).filter(String::isNotBlank).joinToString(" · ")
            if (organizer.isNotBlank()) DetailField(R.string.organizer, organizer)
            if (event.isFreeBusy) Text(stringResource(R.string.fb_only))
            else {
                DetailField(R.string.own_response, response(event.responseStatus))
                actions()
            }
            val people = remember(event.attendees) { Json.decodeFromString<List<Attendee>>(event.attendees) }
            if (people.isNotEmpty()) {
                Text(stringResource(R.string.attendees), style = MaterialTheme.typography.labelLarge)
                people.forEach { Text(listOf(it.name, it.address, response(it.response)).filter(String::isNotBlank).joinToString(" · ")) }
            }
            event.joinUrl?.let { ExternalLink(R.string.join, it) }
            event.webLink?.let { ExternalLink(R.string.open_outlook, it) }
            if (event.bodyText.isNotBlank()) {
                HorizontalDivider()
                SelectionContainer { DetailField(R.string.description, event.bodyText) }
            }
        }
    }
}

@Composable private fun DetailField(label: Int, value: String) {
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable private fun ExternalLink(label: Int, link: String) {
    val context = LocalContext.current
    val uri = remember(link) { Uri.parse(link) }
    if (uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) OutlinedButton({
        try { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        catch (_: ActivityNotFoundException) { Toast.makeText(context, R.string.link_unavailable, Toast.LENGTH_SHORT).show() }
    }) { Text(stringResource(label)) }
}
