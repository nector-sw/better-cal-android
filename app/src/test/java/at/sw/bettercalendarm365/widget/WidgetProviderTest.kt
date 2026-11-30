package at.sw.bettercalendarm365.widget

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
