package at.sw.bettercalendarm365.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.*
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.data.*
import at.sw.bettercalendarm365.reminders.scheduleMidnight
import at.sw.bettercalendarm365.ui.*
import kotlinx.coroutines.flow.first
import java.time.*
import java.time.format.FormatStyle

private val dateKey = stringPreferencesKey("display_date_zone")

internal suspend fun refreshAgenda(context: Context) {
    val widget = AgendaWidget()
    val now = ZonedDateTime.now()
    for (id in GlanceAppWidgetManager(context).getGlanceIds(AgendaWidget::class.java)) {
        updateAppWidgetState(context, id) { it[dateKey] = "${now.toLocalDate()}/${now.zone}" }
        widget.update(context, id)
    }
}

class AgendaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = AgendaWidget()
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleMidnight(context)
    }
}

class AgendaWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val dao = (context.applicationContext as CalendarApplication).db.events()
        fun window(): DateWindow {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            return DateWindow(today, today.plusYears(1).plusDays(1), zone)
        }
        fun rows(w: DateWindow) = dao.agenda(w.first.toString(), w.until.toString(), w.start.toEpochMilli(), w.end.toEpochMilli(), MAX_WIDGET_EVENTS)
        val initialWindow = window()
        val initial = rows(initialWindow).first()
        provideContent {
            val w = remember(currentState<Preferences>()[dateKey]) { window() }
            val entries by remember(w) { rows(w) }.collectAsState(if (w == initialWindow) initial else emptyList())
            WidgetContent(w, remember(w, entries) { widgetDays(entries, w) })
        }
    }
}

@Composable
internal fun WidgetContent(w: DateWindow, days: Map<LocalDate, List<Entry>>) {
    WidgetFrame(w) {
        val context = LocalContext.current
        if (days.isEmpty()) Text(context.getString(R.string.widget_empty), GlanceModifier.padding(12.dp),
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant))
        else LazyColumn(GlanceModifier.fillMaxWidth()) {
            days.forEach { (day, entries) ->
                item { WidgetDayHeading(day, w.first) }
                entries.forEach { row -> item { WidgetEvent(row, w.zone) } }
            }
        }
    }
}

@Composable
internal fun WidgetFrame(w: DateWindow, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    GlanceTheme {
        val colors = GlanceTheme.colors
        Column(GlanceModifier.fillMaxSize().background(colors.widgetBackground).appWidgetBackground().cornerRadius(16.dp)) {
            Text(dateLabel(w.first, locale, FormatStyle.FULL), GlanceModifier.fillMaxWidth().clickable(
                actionStartActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            ).padding(12.dp), style = TextStyle(color = colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp))
            content()
        }
    }
}

@Composable
internal fun WidgetDayHeading(day: LocalDate, today: LocalDate) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    val colors = GlanceTheme.colors
    val label = when (day) {
        today -> context.getString(R.string.today)
        today.plusDays(1) -> context.getString(R.string.tomorrow)
        else -> dateLabel(day, locale, FormatStyle.FULL)
    }
    Text(label, GlanceModifier.fillMaxWidth().background(colors.surfaceVariant)
        .padding(horizontal = 12.dp, vertical = 4.dp),
        style = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.Bold))
}

@Composable
internal fun WidgetEvent(row: Entry, zone: ZoneId) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    val e = row.event
    val time = if (e.isAllDay) context.getString(R.string.all_day)
        else "${e.start(zone).format(hourFormat)}–${e.end(zone).format(hourFormat)}"
    val color = calendarTint(row.color)?.let { ColorProvider(it) } ?: colors.primary
    Row(GlanceModifier.fillMaxWidth().clickable(actionStartActivity(eventIntent(context, e))).padding(horizontal = 12.dp, vertical = 5.dp)) {
        Spacer(GlanceModifier.width(3.dp).height(34.dp).background(color))
        Column(GlanceModifier.padding(start = 8.dp)) {
            Text(time, style = TextStyle(color = colors.primary, fontSize = 12.sp), maxLines = 1)
            val title = e.subject.ifBlank { context.getString(R.string.untitled) }
            Text(if (e.isCancelled) context.getString(R.string.cancelled_event, title) else title,
                style = TextStyle(color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            if (e.location.isNotBlank()) Text(e.location, style = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
        }
    }
}
