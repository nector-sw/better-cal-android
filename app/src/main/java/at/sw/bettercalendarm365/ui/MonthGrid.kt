package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.Entry
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

internal data class MonthCell(val day: LocalDate, val chips: List<Entry>, val hidden: Int)
internal data class MonthWeek(val bars: List<BarSegment>, val lanes: Int, val cells: List<MonthCell>)

internal class MonthEntries(rows: List<Entry>, private val zone: ZoneId) {
    private val bars: List<Entry>
    private val singles: Map<LocalDate, List<Entry>>

    init {
        val (multi, single) = rows.partition { isMultiDay(it, zone) }
        bars = multi
        singles = single.sortedWith(compareByDescending<Entry> { it.event.isAllDay }
            .thenBy { it.event.start(zone) }.thenBy { it.event.subject }).groupBy { it.event.start(zone).toLocalDate() }
    }

    fun week(first: LocalDate): MonthWeek {
        val days = List(7) { first.plusDays(it.toLong()) }
        val row = barRows(bars, days, zone).single()
        val lanes = minOf(row.lanes, 4)
        val cells = days.mapIndexed { column, day ->
            val events = singles[day].orEmpty()
            val chips = events.take(4 - lanes)
            val hidden = events.size - chips.size + row.segments.count { it.lane >= lanes && column in it.from..it.to }
            MonthCell(day, chips, hidden)
        }
        return MonthWeek(row.segments.filter { it.lane < lanes }, lanes, cells)
    }
}

@Composable internal fun MonthView(rows: List<Entry>, anchor: LocalDate, now: ZonedDateTime,
    createDay: ((LocalDate) -> Unit)? = null, open: (Entry) -> Unit = {}, continuous: Boolean = true,
    jumpTo: LocalDate? = anchor, jumpRequest: Int = 0, navigationMonth: YearMonth? = null, onVisibleMonth: (YearMonth) -> Unit = {},
    onVisibleRange: (LocalDate, LocalDate) -> Unit = { _, _ -> }, choose: (LocalDate) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val first = weekStart(anchor.withDayOfMonth(1), locale)
    val month = YearMonth.from(anchor)
    val entries = remember(rows, now.zone) { MonthEntries(rows, now.zone) }
    Column(Modifier.fillMaxSize()) {
        // The continuous list can scroll backwards indefinitely. Pull the fixed weekday header to refresh.
        val headerPull = if (continuous) Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical) else Modifier
        Row(Modifier.fillMaxWidth().then(headerPull)) {
            repeat(7) {
                Text(first.plusDays(it.toLong()).format(DateTimeFormatter.ofPattern("EEE", locale)),
                    Modifier.weight(1f).padding(4.dp), style = MaterialTheme.typography.labelSmall)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val header = with(density) { maxOf(24.dp, 21.sp.toDp()) }
            val slot = with(density) { maxOf(16.dp, 15.sp.toDp() + 2.dp) }
            val minimum = header + slot * 5 + 2.dp
            @Composable fun week(start: LocalDate, dominant: YearMonth, height: Dp) {
                val layout = remember(entries, start) { entries.week(start) }
                MonthWeekRow(layout, height, header, slot, continuous, dominant, now, locale, open, choose, createDay)
            }
            if (continuous) {
                val height = maxOf(minimum, maxHeight / 5)
                val leadingWeeks = if (maxHeight >= height * 3) 1L else 0L
                ContinuousWeeks(anchor, jumpTo, jumpRequest, navigationMonth, leadingWeeks, locale, onVisibleMonth, onVisibleRange) { start, dominant ->
                    week(start, dominant, height)
                }
            } else {
                val weeks = ((month.lengthOfMonth() + anchor.withDayOfMonth(1).toEpochDay() - first.toEpochDay() + 6) / 7).toInt()
                val height = maxOf(minimum, maxHeight / weeks)
                LaunchedEffect(first, weeks) {
                    onVisibleRange(first, first.plusWeeks(weeks.toLong()))
                    onVisibleMonth(month)
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    repeat(weeks) { week(first.plusWeeks(it.toLong()), month, height) }
                }
            }
        }
    }
}

private data class MonthViewport(val first: LocalDate, val until: LocalDate, val dominant: YearMonth)

private fun viewport(info: LazyListLayoutInfo): MonthViewport? {
    val visible = info.visibleItemsInfo.filter { it.offset < info.viewportEndOffset && it.offset + it.size > info.viewportStartOffset }
    if (visible.isEmpty()) return null
    val area = mutableMapOf<YearMonth, Int>()
    for (item in visible) {
        val first = LocalDate.ofEpochDay(item.key as Long)
        val pixels = minOf(item.offset + item.size, info.viewportEndOffset) - maxOf(item.offset, info.viewportStartOffset)
        repeat(7) {
            val month = YearMonth.from(first.plusDays(it.toLong()))
            area[month] = area.getOrDefault(month, 0) + pixels
        }
    }
    return MonthViewport(LocalDate.ofEpochDay(visible.first().key as Long),
        LocalDate.ofEpochDay(visible.last().key as Long).plusWeeks(1), area.maxBy { it.value }.key)
}

@Composable private fun ContinuousWeeks(anchor: LocalDate, jumpTo: LocalDate?, jumpRequest: Int, navigationMonth: YearMonth?,
    leadingWeeks: Long, locale: Locale, onVisibleMonth: (YearMonth) -> Unit, onVisibleRange: (LocalDate, LocalDate) -> Unit,
    week: @Composable (LocalDate, YearMonth) -> Unit) = key(weekStart(LocalDate.ofEpochDay(0), locale)) {
    val center = weekStart(jumpTo ?: anchor, locale)
    var first by rememberSaveable { mutableStateOf(center.minusWeeks(110)) }
    var until by rememberSaveable { mutableStateOf(center.plusWeeks(111)) }
    val count = ((until.toEpochDay() - first.toEpochDay()) / 7).toInt()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = 110 - leadingWeeks.toInt())
    var lastJump by rememberSaveable { mutableStateOf(jumpTo) }
    var lastRequest by rememberSaveable { mutableIntStateOf(jumpRequest) }
    var dominant by rememberSaveable { mutableStateOf(YearMonth.from(center)) }
    val reportMonth by rememberUpdatedState(onVisibleMonth)
    val reportRange by rememberUpdatedState(onVisibleRange)
    LaunchedEffect(jumpTo, jumpRequest, leadingWeeks) {
        if (jumpTo != null && (lastJump != jumpTo || lastRequest != jumpRequest)) {
            val target = weekStart(jumpTo, locale).minusWeeks(leadingWeeks)
            if (target < first || target.plusWeeks(6) > until) {
                first = minOf(first, target.minusWeeks(110))
                until = maxOf(until, target.plusWeeks(111))
                val expanded = ((until.toEpochDay() - first.toEpochDay()) / 7).toInt()
                snapshotFlow { list.layoutInfo.totalItemsCount }.first { it >= expanded }
            }
            list.scrollToItem(((target.toEpochDay() - first.toEpochDay()) / 7).toInt())
        }
        lastJump = jumpTo
        lastRequest = jumpRequest
    }
    LaunchedEffect(list, jumpTo, jumpRequest, navigationMonth, leadingWeeks) {
        var reportedMonth: YearMonth? = null
        var reportedRange: Pair<LocalDate, LocalDate>? = null
        // Coalesce a gesture/fling into its settled viewport. Keys still identify the right dates after a prepend.
        snapshotFlow {
            if (lastJump == jumpTo && lastRequest == jumpRequest) viewport(list.layoutInfo)?.let { it to list.isScrollInProgress } else null
        }.filterNotNull().collect { (view, scrolling) ->
            val month = if (navigationMonth != null && view.first == center.minusWeeks(leadingWeeks) &&
                list.firstVisibleItemScrollOffset == 0) navigationMonth else view.dominant
            if (!scrolling && month != reportedMonth) {
                dominant = month
                reportMonth(month)
                reportedMonth = month
            }
            val range = view.first to view.until
            if (!scrolling && range != reportedRange) {
                reportRange(view.first, view.until)
                reportedRange = range
            }
            if (view.first in first..first.plusWeeks(6)) first = first.minusWeeks(110)
            if (view.until in until.minusWeeks(6)..until) until = until.plusWeeks(110)
        }
    }
    val origin = first
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        items(count, key = { origin.plusWeeks(it.toLong()).toEpochDay() }) { week(origin.plusWeeks(it.toLong()), dominant) }
    }
}

@Composable private fun MonthWeekRow(week: MonthWeek, height: Dp, header: Dp, slot: Dp, continuous: Boolean,
    dominant: YearMonth, now: ZonedDateTime, locale: Locale, open: (Entry) -> Unit, choose: (LocalDate) -> Unit,
    createDay: ((LocalDate) -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val boundaryFormat = remember(locale) { DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd"), locale) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
        val dayWidth = maxWidth / 7
        Row(Modifier.fillMaxSize()) {
            for (cell in week.cells) {
                val date = cell.day
                val today = date == now.toLocalDate()
                val boundary = continuous && date.dayOfMonth == 1
                val background = if (YearMonth.from(date) == dominant) scheme.surface else scheme.surfaceContainerLow
                Column(Modifier.weight(1f).fillMaxHeight().background(background).drawBehind {
                    drawLine(scheme.outlineVariant, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                    drawLine(scheme.outlineVariant, Offset.Zero, Offset(0f, size.height))
                    if (continuous && date.dayOfMonth <= 7) {
                        drawLine(scheme.primary, Offset.Zero, Offset(size.width, 0f), 3.dp.toPx())
                        if (boundary) drawLine(scheme.primary, Offset.Zero, Offset(0f, size.height), 2.dp.toPx())
                    }
                }.combinedClickable(onClick = { choose(date) }, onLongClick = createDay?.let { { it(date) } })) {
                    Box(Modifier.height(header).padding(horizontal = 2.dp), contentAlignment = Alignment.CenterStart) {
                        val shape = RoundedCornerShape(8.dp)
                        Text(if (boundary) date.format(boundaryFormat) else date.dayOfMonth.toString(),
                            Modifier.background(if (today) scheme.primary else Color.Transparent, shape)
                                .then(if (boundary) Modifier.border(1.dp, scheme.primary, shape) else Modifier)
                                .padding(horizontal = 3.dp), color = if (today) scheme.onPrimary else scheme.onSurface,
                            style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    Spacer(Modifier.height(slot * week.lanes))
                    for (entry in cell.chips) Chip(entry, Modifier.fillMaxWidth().height(slot), open,
                        zone = now.zone, compact = true, onLongClick = createDay?.let { { it(date) } })
                    if (cell.hidden > 0) Text(stringResource(R.string.more_events, cell.hidden),
                        Modifier.fillMaxWidth().height(slot).combinedClickable(onClick = { choose(date) },
                            onLongClick = createDay?.let { { it(date) } }).padding(horizontal = 3.dp),
                        style = MaterialTheme.typography.labelSmall, color = scheme.primary)
                }
            }
        }
        for (bar in week.bars) MonthBar(bar, now.zone, week.cells, open, createDay,
            Modifier.offset(x = dayWidth * bar.from, y = header + slot * bar.lane)
                .size(dayWidth * (bar.to - bar.from + 1), slot))
    }
}

@Composable private fun MonthBar(bar: BarSegment, zone: ZoneId, cells: List<MonthCell>, open: (Entry) -> Unit,
    createDay: ((LocalDate) -> Unit)?, modifier: Modifier) {
    val color = tint(bar.entry)
    val ink = barTextColor(color)
    val start = if (bar.before) 0.dp else 4.dp
    val end = if (bar.after) 0.dp else 4.dp
    val markers = chipMarkers(bar.entry.event)
    Row(modifier.padding(1.dp).alpha(if (markers.faded) .62f else 1f)
        .background(color, RoundedCornerShape(start, end, end, start)).semantics(mergeDescendants = true) {
            onClick { open(bar.entry); true }
            if (createDay != null) onLongClick { createDay(cells[bar.from].day); true }
        }.pointerInput(bar, open, createDay) {
            detectTapGestures(onTap = { open(bar.entry) }, onLongPress = createDay?.let { create -> { point ->
                val index = (point.x / size.width * (bar.to - bar.from + 1)).toInt() + bar.from
                create(cells[index.coerceIn(bar.from, bar.to)].day)
            } })
        }.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            if (bar.before) Text("‹", fontSize = 11.sp, lineHeight = 12.sp)
            if (markers.online) MeetingIcon()
            Text(chipLabel(bar.entry.event, markers, zone, !bar.before), Modifier.weight(1f), fontSize = 10.sp, lineHeight = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textDecoration = if (markers.strike) TextDecoration.LineThrough else null)
            if (bar.after) Text("›", fontSize = 11.sp, lineHeight = 12.sp)
        }
    }
}
