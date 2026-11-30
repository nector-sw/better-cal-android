package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.Event
import java.time.ZoneId

internal data class ChipMarkers(val response: String, val strike: Boolean, val faded: Boolean,
    val recurring: Boolean, val online: Boolean)

internal fun chipMarkers(event: Event): ChipMarkers {
    val status = event.responseStatus.takeUnless { event.isOrganizer == true || event.isFreeBusy }
    val declined = status == "declined"
    val response = when (status) {
        "notResponded" -> "?"
        "none", "" -> if (event.isOrganizer == false || event.organizerAddress.isNotBlank() || event.attendees != "[]") "?" else ""
        "tentative", "tentativelyAccepted" -> "~"
        else -> ""
    }
    return ChipMarkers(response, declined || event.isCancelled, declined,
        event.seriesMasterId != null || event.type == "occurrence" || event.type == "exception",
        event.hasMeetingLink || event.isOnlineMeeting || !event.joinUrl.isNullOrBlank())
}

@Composable internal fun chipLabel(event: Event, markers: ChipMarkers, zone: ZoneId, withTime: Boolean) =
    listOfNotNull(markers.response.takeIf { it.isNotEmpty() }, if (withTime && !event.isAllDay) event.start(zone).format(hourFormat) else null,
        "↻".takeIf { markers.recurring }, title(event)).joinToString(" ")

@Composable internal fun MeetingIcon() {
    val label = stringResource(R.string.teams)
    val color = LocalContentColor.current
    Canvas(Modifier.size(9.dp).semantics { contentDescription = label }) {
        val w = size.width
        drawRect(color, topLeft = Offset(0f, .22f * w), size = Size(.65f * w, .56f * w))
        drawPath(Path().apply {
            moveTo(.64f * w, .46f * w)
            lineTo(w, .22f * w)
            lineTo(w, .78f * w)
            close()
        }, color)
    }
}
