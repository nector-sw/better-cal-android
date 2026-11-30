package at.sw.bettercalendarm365.widget

import android.app.Activity
import android.view.View
import android.appwidget.AppWidgetHostView
import android.widget.ListView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.descendants
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.compose
import at.sw.bettercalendarm365.CalendarApplication
import at.sw.bettercalendarm365.data.*
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.pm.PackageManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetProviderTest {
    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    @Test fun providerRendersRoomSelectionAndExcludesFreeBusy() {
        val app = RuntimeEnvironment.getApplication() as CalendarApplication
        val dao = app.db.dao()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insert(Account("a", "Lab", "", "lab.example", msalId = "binding", state = AccountState.SIGN_IN_NEEDED))
            dao.insertCalendars(listOf(CalendarRow("a", "c", "Team", null, true, true, true),
                CalendarRow("a", "person", "Desk", null, false, false, true, isPerson = true)))
            val event = Event("a", "c", "work", now, now + 60_000, subject = "Selected event")
            app.db.events().put(listOf(event, event.copy(calendarId = "person", eventId = "busy", subject = "Private block", isFreeBusy = true)))
        }
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            fun render(): List<String> {
                val views = runBlocking { AgendaWidget().compose(activity, size = DpSize(300.dp, 330.dp)) }
                val host = AppWidgetHostView(activity)
                host.addView(views.apply(activity, host))
                val texts = mutableListOf<String>()
                fun collect(view: View) {
                    if (view is android.widget.TextView) texts.add(view.text.toString())
                    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
                }
                collect(host)
                host.descendants.filterIsInstance<ListView>().forEach { list ->
                    val adapter = list.adapter
                    for (i in 0 until adapter.count) collect(adapter.getView(i, null, list))
                }
                return texts
            }
            val selected = render()
            assertTrue(selected.toString(), "Selected event" in selected)
            assertFalse("Private block" in selected)
            runBlocking { dao.select("a", "c", false) }
            val hidden = render()
            assertFalse("Selected event" in hidden)
            assertTrue(app.getString(at.sw.bettercalendarm365.R.string.widget_empty) in hidden)
        }
    }

    @Test fun receiverPointsToResizableTwoCellHomeScreenProvider() {
        val context = RuntimeEnvironment.getApplication()
        val receiver = context.packageManager.getReceiverInfo(ComponentName(context, AgendaWidgetReceiver::class.java),
            PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        receiver.loadXmlMetaData(context.packageManager, AppWidgetManager.META_DATA_APPWIDGET_PROVIDER).use { xml ->
            while (xml.next() != org.xmlpull.v1.XmlPullParser.START_TAG) {}
            assertEquals("appwidget-provider", xml.name)
            val ns = "http://schemas.android.com/apk/res/android"
            assertEquals(2, xml.getAttributeIntValue(ns, "targetCellWidth", 0))
            assertEquals(2, xml.getAttributeIntValue(ns, "targetCellHeight", 0))
            assertEquals(AppWidgetProviderInfo.RESIZE_BOTH, xml.getAttributeIntValue(ns, "resizeMode", 0))
            assertEquals(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, xml.getAttributeIntValue(ns, "widgetCategory", 0))
            assertNotEquals(0, xml.getAttributeResourceValue(ns, "initialLayout", 0))
        }
    }
}
