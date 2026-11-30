package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal val hourFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
internal fun dateLabel(day: LocalDate, locale: Locale, style: FormatStyle = FormatStyle.MEDIUM): String =
    DateTimeFormatter.ofLocalizedDate(style).withLocale(locale).format(day)

internal fun calendarTint(value: String?): Color? {
    val rgb = when (value?.lowercase(Locale.ROOT)) {
        "lightblue" -> "#2f7fd8"; "lightgreen" -> "#2e9d4f"; "lightorange" -> "#e07b1f"
        "lightgray" -> "#7a828f"; "lightyellow" -> "#b8960b"; "lightteal" -> "#14988f"
        "lightpink" -> "#d0498f"; "lightbrown" -> "#94643c"; "lightred" -> "#d23f3f"
        "maxcolor", "auto", null -> return null
        else -> value
    }
    if (rgb.startsWith("#") && rgb.length == 7) {
        val hex = rgb.drop(1)
        return if (hex.all { it.digitToIntOrNull(16) != null }) Color(0xff000000.toInt() or hex.toInt(16)) else null
    }
    return runCatching { Color(android.graphics.Color.parseColor(rgb)) }.getOrNull()
}

@Composable internal fun title(e: Event): String {
    if (e.isFreeBusy) return stringResource(availabilityLabel(e.showAs))
    val text = e.subject.ifBlank { stringResource(R.string.untitled) }
    return if (e.isCancelled) stringResource(R.string.cancelled_event, text) else text
}

@Composable internal fun EventRow(row: Entry, zone: ZoneId, open: (Entry) -> Unit,
    withDate: Boolean = false, multiAccount: Boolean = false, show: ((Entry) -> Unit)? = null, agendaTime: String? = null) {
    val event = row.event
    val from = event.start(zone)
    val to = event.end(zone)
    val time = agendaTime ?: if (event.isAllDay) stringResource(R.string.all_day) else "${from.format(hourFormat)} – ${to.format(hourFormat)}"
    val meta = if (withDate) dateLabel(from.toLocalDate(), LocalConfiguration.current.locales[0]) + " · " + time else time
    Row(Modifier.fillMaxWidth().clickable { open(row) }.padding(horizontal = 16.dp, vertical = 9.dp)
        .height(IntrinsicSize.Min)) {
        Spacer(Modifier.width(4.dp).fillMaxHeight().background(tint(row), RoundedCornerShape(4.dp)))
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(title(event), style = MaterialTheme.typography.titleMedium)
            if (event.location.isNotBlank()) Text(event.location, style = MaterialTheme.typography.bodyMedium)
            if (withDate) {
                Text(listOfNotNull(row.calendarName, row.accountLabel.takeIf { multiAccount },
                    event.organizerName.ifBlank { event.organizerAddress }.takeIf(String::isNotBlank)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall)
            }
            if (show != null) TextButton(onClick = { show(row) }) { Text(stringResource(R.string.show_calendar)) }
        }
    }
    HorizontalDivider()
}

@Composable internal fun AgendaView(rows: List<Entry>, window: DateWindow, open: (Entry) -> Unit,
    more: (() -> Unit)? = null, createDay: ((LocalDate) -> Unit)? = null,
    now: ZonedDateTime = ZonedDateTime.now(window.zone)) {
    val locale = LocalConfiguration.current.locales[0]
    val days = remember(rows, window) { agendaDays(rows, window) }
    val state = rememberLazyListState()
    val next by rememberUpdatedState(more)
    LaunchedEffect(state) {
        snapshotFlow {
            val info = state.layoutInfo
            state.isScrollInProgress && info.visibleItemsInfo.lastOrNull()?.index?.let { it >= info.totalItemsCount - 3 } == true
        }.collect { nearEnd -> if (nearEnd) next?.invoke() }
    }
    LazyColumn(Modifier.fillMaxSize(), state = state) {
        days.forEach { (day, dayRows) ->
            item { Section(dateLabel(day, locale, FormatStyle.FULL), Modifier.dayHold(day, createDay)) }
            items(dayRows) { item ->
                val event = item.entry.event
                val running = item.isRunning(day, now, window.zone)
                val label = buildList {
                    if (running) add(stringResource(R.string.agenda_running))
                    if (item.through != null && !running) add(if (event.isAllDay) stringResource(R.string.all_day)
                        else event.start(window.zone).format(hourFormat))
                    if (item.through == null && running) add(if (event.isAllDay) stringResource(R.string.all_day)
                        else "${event.start(window.zone).format(hourFormat)} – ${event.end(window.zone).format(hourFormat)}")
                    item.through?.let { add(stringResource(R.string.agenda_until, agendaDate(it, locale))) }
                }.joinToString(" · ").ifEmpty { null }
                EventRow(item.entry, window.zone, open, agendaTime = label)
            }
        }
        if (days.isEmpty()) item { Section(stringResource(R.string.empty_agenda)) }
        if (more != null) item { TextButton(more) { Text(stringResource(R.string.more_days)) } }
    }
}

internal fun Modifier.dayHold(day: LocalDate, create: ((LocalDate) -> Unit)?): Modifier =
    if (create == null) this else pointerInput(day, create) { detectTapGestures(onLongPress = { create(day) }) }

@Composable internal fun Section(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable internal fun TimeGrid(rows: List<Entry>, first: LocalDate, count: Int, now: ZonedDateTime,
    open: (Entry) -> Unit, create: ((LocalDateTime) -> Unit)? = null, createDay: ((LocalDate) -> Unit)? = null) {
    if (count < 1) return
    val days = remember(first, count) { List(count) { first.plusDays(it.toLong()) } }
    val zone = now.zone
    val locale = LocalConfiguration.current.locales[0]
    val fmt = DateTimeFormatter.ofPattern("EEE d", locale)
    val hour = 62.dp
    val gutter = 53.dp
    val scroll = rememberScrollState(with(LocalDensity.current) { (hour * 7).roundToPx() })
    Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.width(gutter))
        for (day in days) Text(day.format(fmt), Modifier.weight(1f).dayHold(day, createDay).padding(vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (day == now.toLocalDate()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
    Row(Modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.grid_all_day), Modifier.width(gutter).padding(start = 2.dp), maxLines = 1,
            style = MaterialTheme.typography.labelSmall)
        AllDayStrip(rows, days, zone, Modifier.weight(1f), open)
    }
    HorizontalDivider()
    Row(Modifier.fillMaxSize().verticalScroll(scroll)) {
        Column(Modifier.width(gutter)) {
            repeat(24) { Text("%02d:00".format(Locale.ROOT, it), Modifier.height(hour).padding(start = 2.dp),
                style = MaterialTheme.typography.labelSmall) }
        }
        for (day in days) TimedDay(rows, day, now, Modifier.weight(1f), open, create)
    }
}

@Composable internal fun TimedDay(rows: List<Entry>, day: LocalDate, now: ZonedDateTime, modifier: Modifier, open: (Entry) -> Unit,
    create: ((LocalDateTime) -> Unit)? = null) {
    val hour = 62.dp
    val zone = now.zone
    val line = MaterialTheme.colorScheme.outlineVariant
    BoxWithConstraints(modifier.height(hour * 24)) {
        val width = maxWidth
        if (create != null) Spacer(Modifier.fillMaxSize().testTag("slots-$day").pointerInput(day, create) {
            detectTapGestures(onLongPress = { point ->
                val slot = (point.y / hour.toPx() * 2).toInt().coerceIn(0, 47)
                create(day.atStartOfDay().plusMinutes(slot * 30L))
            })
        })
        Spacer(Modifier.width(1.dp).fillMaxHeight().background(line))
        repeat(24) { HorizontalDivider(Modifier.offset(y = hour * it), color = line) }
        val until = stringResource(R.string.grid_until)
        val continued = stringResource(R.string.grid_continued)
        for (slot in remember(rows, day, zone) { slots(rows, day, zone) }) {
            val w = width / slot.lanes
            val label = slotTimeLabel(slot.entry, day, zone, until, continued)
            Chip(slot.entry, Modifier.offset(x = w * slot.lane, y = hour * (slot.start / 60f))
                .size(w, maxOf(hour * ((slot.end - slot.start) / 60f), 18.dp)), open, timed = true, showTime = w >= 36.dp, zone = zone, timeLabel = label)
        }
        if (day == now.toLocalDate()) HorizontalDivider(Modifier.offset(y = hour * (now.toLocalTime().toSecondOfDay() / 3600f)),
            thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable internal fun Chip(entry: Entry, modifier: Modifier, open: (Entry) -> Unit, timed: Boolean = false,
    showTime: Boolean = true, zone: ZoneId = ZoneId.systemDefault(), compact: Boolean = false,
    onLongClick: (() -> Unit)? = null, timeLabel: String? = null) {
    val markers = chipMarkers(entry.event)
    val color = tint(entry)
    val decoration = if (markers.strike) TextDecoration.LineThrough else null
    Row(modifier.padding(1.dp).alpha(if (markers.faded) .62f else 1f)
        .clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = .22f))
        .combinedClickable(onClick = { open(entry) }, onLongClick = onLongClick)) {
        Column(Modifier.padding(horizontal = if (compact) 1.dp else 3.dp, vertical = if (compact) 0.dp else 1.dp)) {
            if (timed && showTime) Text(timeLabel ?: entry.event.start(zone).format(hourFormat), fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (markers.online) MeetingIcon()
                Text(chipLabel(entry.event, markers, zone, compact), style = MaterialTheme.typography.labelSmall,
                    fontSize = if (compact) 10.sp else MaterialTheme.typography.labelSmall.fontSize,
                    lineHeight = if (compact) 13.sp else MaterialTheme.typography.labelSmall.lineHeight,
                    letterSpacing = if (compact) 0.sp else MaterialTheme.typography.labelSmall.letterSpacing,
                    textDecoration = decoration, softWrap = !compact, maxLines = if (timed && showTime) 2 else 1,
                    overflow = if (compact) TextOverflow.Clip else TextOverflow.Ellipsis)
            }
        }
    }
}
