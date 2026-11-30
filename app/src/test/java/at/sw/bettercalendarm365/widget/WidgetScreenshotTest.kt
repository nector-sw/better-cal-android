package at.sw.bettercalendarm365.widget

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.*
import at.sw.bettercalendarm365.data.*
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE-w360dp-h600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetScreenshotTest {
    private val today = LocalDate.parse("2026-05-12")
    private val window = DateWindow(today, today.plusDays(30), ZoneId.of("Europe/Vienna"))
    private fun row(subject: String, location: String, day: Long, hour: Int, color: String): Entry {
        val start = today.plusDays(day).atTime(hour, 0).atZone(window.zone)
        return Entry(Event("lab", color, subject, start.toInstant().toEpochMilli(), start.plusHours(1).toInstant().toEpochMilli(),
            subject = subject, location = location), "Team", color, "Labor")
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun capture(mode: String) {
        val rows = listOf(row("Projekttag", "", 0, 0, "#388b79").let {
            it.copy(event = it.event.copy(isAllDay = true, allDayStartDate = today.toString(), allDayEndDate = today.plusDays(1).toString()))
        }, row("Entwurfsrunde", "Raum West", 0, 10, "#ce7935"), row("Modellbau", "Atelier", 1, 9, "#388b79"))
        val fixture = object : GlanceAppWidget() {
            override suspend fun provideGlance(context: Context, id: GlanceId) {
                // A standalone RemoteViews host cannot bind the launcher's collection adapter.
                provideContent {
                    WidgetFrame(window) {
                        for ((day, entries) in widgetDays(rows, window)) {
                            WidgetDayHeading(day, window.first)
                            entries.forEach { WidgetEvent(it, window.zone) }
                        }
                    }
                }
            }
        }
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val views = runBlocking { fixture.compose(activity, size = DpSize(300.dp, 330.dp)) }
            val host = FrameLayout(activity)
            val frame = FrameLayout(activity)
            activity.setContentView(frame)
            frame.addView(host, FrameLayout.LayoutParams(300, 330))
            host.addView(views.apply(activity, host))
            host.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(330, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 300, 330)
            val matches = ArrayList<View>()
            host.findViewsWithText(matches, "Entwurfsrunde", View.FIND_VIEWS_WITH_TEXT)
            check(matches.isNotEmpty())
            host.captureRoboImage("widget-de-$mode.png")
        }
    }

    @Test fun light() = capture("light")
    @Test @Config(qualifiers = "de-rDE-w360dp-h600dp-night-mdpi") fun dark() = capture("dark")
}
