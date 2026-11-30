package at.sw.bettercalendarm365.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.launch

internal fun periodTitle(view: CalendarView, day: LocalDate, locale: Locale): String {
    val skeleton = when (view) {
        CalendarView.Week -> "MMMd"
        CalendarView.Day -> "EEEMMMd"
        else -> "MMMMy"
    }
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
    val fmt = DateTimeFormatter.ofPattern(pattern, locale)
    if (view != CalendarView.Week) return day.format(fmt)
    val first = weekStart(day, locale)
    return first.format(fmt) + " – " + first.plusDays(6).format(fmt)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CalendarFrame(view: CalendarView, anchor: LocalDate, now: ZonedDateTime, busy: Boolean,
    refresh: () -> Unit, move: (Long) -> Unit, today: () -> Unit, search: () -> Unit,
    jump: (LocalDate) -> Unit = {}, titleMonth: YearMonth? = null, holdDay: ((LocalDate) -> Unit)? = null,
    mode: CalendarLayoutMode = CalendarLayoutMode.Top, drawer: @Composable ((() -> Unit) -> Unit) -> Unit = {},
    columnBar: @Composable () -> Unit = {}, dock: @Composable () -> Unit = {}, create: () -> Unit = {},
    retryPeriod: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val titleDate = if (view == CalendarView.Month) titleMonth?.atDay(1) ?: anchor else anchor
    var datePicker by rememberSaveable { mutableStateOf(false) }
    if (datePicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = titleDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog({ datePicker = false }, confirmButton = {
            TextButton({ state.selectedDateMillis?.let { jump(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; datePicker = false },
                enabled = state.selectedDateMillis != null) { Text(stringResource(R.string.ok)) }
        }, dismissButton = { TextButton({ datePicker = false }) { Text(stringResource(R.string.cancel)) } }) { DatePicker(state) }
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val open = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open
    val navigate by rememberUpdatedState(move)
    val swipe = Modifier.pointerInput(view) {
        var distance = 0f
        detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
            if (abs(distance) > 48.dp.toPx()) navigate(if (distance < 0) 1 else -1)
        }) { change, dx -> distance += dx; change.consume() }
    }
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    // A horizontally scrolling grid owns its drag. Page only with the distance left at its edge.
    val gridEdge = remember(view, threshold) {
        object : NestedScrollConnection {
            var remainder = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && (consumed.x != 0f || available.x != 0f)) {
                    if (consumed.x != 0f || remainder * available.x < 0f) remainder = 0f
                    remainder += available.x
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (abs(remainder) > threshold) navigate(if (remainder < 0f) 1 else -1)
                remainder = 0f
                return Velocity.Zero
            }
        }
    }
    BackHandler(open) { scope.launch { drawerState.close() } }
    ModalNavigationDrawer(drawerState = drawerState, gesturesEnabled = open, drawerContent = {
        ModalDrawerSheet(Modifier.width(320.dp), windowInsets = WindowInsets(0)) {
            if (open) drawer { action -> action(); scope.launch { drawerState.close() } }
        }
    }) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).then(swipe), verticalAlignment = Alignment.CenterVertically) {
                ChromeButton(R.string.menu) { scope.launch { drawerState.open() } }
                Column(Modifier.weight(1f).combinedClickable(onClick = { datePicker = true },
                    onLongClick = holdDay?.takeIf { view == CalendarView.Day }?.let { { it(anchor) } })) {
                    Text(periodTitle(view, titleDate, locale), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    val week = WeekFields.of(locale)
                    Text(if (view == CalendarView.Week) stringResource(R.string.week_number_year,
                        anchor.get(week.weekOfWeekBasedYear()), anchor.get(week.weekBasedYear())) else stringResource(view.label),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val todayLabel = stringResource(R.string.today)
                IconButton(today, Modifier.semantics { contentDescription = todayLabel }) {
                    val ink = LocalContentColor.current
                    Box(contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(22.dp)) {
                            val w = size.width
                            drawRoundRect(ink, Offset(w*.08f, w*.17f), androidx.compose.ui.geometry.Size(w*.84f, w*.77f),
                                androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                            drawLine(ink, Offset(w*.08f,w*.37f), Offset(w*.92f,w*.37f), 1.5.dp.toPx())
                            for (x in listOf(.3f, .7f)) drawLine(ink, Offset(w*x,0f), Offset(w*x,w*.25f), 1.5.dp.toPx())
                        }
                        Text(now.dayOfMonth.toString(), Modifier.padding(top = 5.dp).clearAndSetSemantics {},
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                val searchLabel = stringResource(R.string.search)
                IconButton(search, Modifier.semantics { contentDescription = searchLabel }) {
                    val ink = LocalContentColor.current
                    Canvas(Modifier.size(20.dp)) {
                        drawCircle(ink, size.width * .3f, Offset(size.width * .4f, size.height * .4f), style = Stroke(2.dp.toPx()))
                        drawLine(ink, Offset(size.width * .62f, size.height * .62f), Offset(size.width * .94f, size.height * .94f), 2.dp.toPx())
                    }
                }
            }
            if (mode == CalendarLayoutMode.Top) CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) { columnBar() }
            HorizontalDivider()
            Box(Modifier.fillMaxSize()) {
                PullToRefreshBox(busy, refresh, Modifier.fillMaxSize().testTag("calendar-content").nestedScroll(gridEdge).then(swipe)
                    .padding(bottom = if (mode == CalendarLayoutMode.Dock) 80.dp else 0.dp)) {
                    Column(Modifier.fillMaxSize()) { content() }
                }
                // The notice can be dismissed so it never hides cached events for good; a new failure shows it again.
                var noticeHidden by remember { mutableStateOf(false) }
                LaunchedEffect(retryPeriod == null) { if (retryPeriod == null) noticeHidden = false }
                if (retryPeriod != null && !noticeHidden) {
                    val dismissLabel = stringResource(R.string.dismiss_notice)
                    Snackbar(Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp), action = {
                        TextButton(retryPeriod) { Text(stringResource(R.string.fb_retry), color = MaterialTheme.colorScheme.inversePrimary) }
                    }, dismissAction = {
                        TextButton({ noticeHidden = true }, Modifier.semantics { contentDescription = dismissLabel }) {
                            Text("✕", color = MaterialTheme.colorScheme.inverseOnSurface)
                        }
                    }) { Text(stringResource(R.string.period_load_failed)) }
                }
                Row(Modifier.align(Alignment.BottomEnd).fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { if (mode == CalendarLayoutMode.Dock) dock() }
                    val label = stringResource(R.string.new_event)
                    FloatingActionButton(create, Modifier.semantics { contentDescription = label }) {
                        Text("+", style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
        }
    }
}

@Composable internal fun ChromeButton(id: Int, action: () -> Unit) {
    val label = stringResource(id)
    IconButton(action, Modifier.semantics { contentDescription = label }) {
        ChromeIcon(id)
    }
}
