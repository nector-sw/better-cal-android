package at.sw.bettercalendarm365

import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class ManifestTest {
    @Test fun mergedManifestRetainsSyncPermissionsAndDisablesBackupAndTransfer() {
        val config = Properties()
        requireNotNull(javaClass.getResourceAsStream("/com/android/tools/test_config.properties")).use(config::load)
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        val manifest = parser.parse(File(config.getProperty("android_merged_manifest"))).documentElement
        val android = "http://schemas.android.com/apk/res/android"
        val permissions = manifest.elements("uses-permission").map { it.getAttributeNS(android, "name") }.toSet()
        assertEquals(setOf("android.permission.NFC", "android.permission.INTERNET",
            "android.permission.POST_NOTIFICATIONS", "android.permission.USE_EXACT_ALARM",
            "android.permission.ACCESS_NETWORK_STATE", "android.permission.WAKE_LOCK",
            "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.FOREGROUND_SERVICE"), permissions)
        val application = manifest.elements("application").single()
        val receivers = application.elements("receiver").associateBy { it.getAttributeNS(android, "name") }
        val reminder = receivers.getValue("at.sw.bettercalendarm365.reminders.ReminderReceiver")
        assertEquals("false", reminder.getAttributeNS(android, "exported"))
        assertEquals(setOf("BOOT_COMPLETED", "TIME_SET", "TIMEZONE_CHANGED", "MY_PACKAGE_REPLACED"),
            reminder.elements("action").map { it.getAttributeNS(android, "name").substringAfterLast('.') }.toSet())
        val widget = receivers.getValue("at.sw.bettercalendarm365.widget.AgendaWidgetReceiver")
        assertEquals("android.appwidget.action.APPWIDGET_UPDATE", widget.elements("action").single().getAttributeNS(android, "name"))
        assertEquals("false", application.getAttributeNS(android, "allowBackup"))
        val resource = application.getAttributeNS(android, "dataExtractionRules")
        assertEquals("@xml/data_extraction_rules", resource)
        val rules = parser.parse(File("src/main/res/${resource.removePrefix("@")}.xml")).documentElement
        val domains = setOf("root", "database", "file", "sharedpref", "external",
            "device_root", "device_database", "device_file", "device_sharedpref")
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val excluded = rules.elements(mode).single().elements("exclude")
            assertEquals(domains, excluded.filter { it.getAttribute("path") == "." }
                .map { it.getAttribute("domain") }.toSet())
        }
    }

    private fun Element.elements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }
}
