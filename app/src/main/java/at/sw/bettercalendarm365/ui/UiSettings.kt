package at.sw.bettercalendarm365.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import at.sw.bettercalendarm365.data.ColumnSelection

internal enum class CalendarLayoutMode { Top, Dock }

internal class UiSettings(private val prefs: SharedPreferences, legacyConfirm: Boolean) {
    var mode by mutableStateOf(if (prefs.getString("layout", null) == "dock") CalendarLayoutMode.Dock else CalendarLayoutMode.Top)
        private set
    var continuousMonth by mutableStateOf(prefs.getBoolean("continuous_month", true))
        private set
    var confirm by mutableStateOf(prefs.getBoolean("confirm", legacyConfirm))
        private set
    // An absent preference follows all columns, including newly created ones.
    var visibleIds by mutableStateOf(prefs.getStringSet("visible_columns", null)?.mapNotNull(String::toLongOrNull)?.toSet())
        private set

    fun chooseMode(value: CalendarLayoutMode) {
        mode = value
        prefs.edit().putString("layout", if (value == CalendarLayoutMode.Dock) "dock" else "top").apply()
    }
    fun scrollMonths(value: Boolean) {
        continuousMonth = value
        prefs.edit().putBoolean("continuous_month", value).apply()
    }
    fun confirmMail(value: Boolean) {
        confirm = value
        prefs.edit().putBoolean("confirm", value).apply()
    }
    fun showColumns(ids: Set<Long>?) {
        visibleIds = ids
        prefs.edit().putStringSet("visible_columns", ids?.map(Long::toString)?.toSet()).apply()
    }
}

@Composable internal fun rememberUiSettings(): UiSettings {
    val context = LocalContext.current
    val legacy = editorPrefs()
    return remember(context) { UiSettings(context.getSharedPreferences("ui_settings", Context.MODE_PRIVATE),
        legacy.getBoolean("confirm", true)) }
}

internal fun visibleCalendarKeys(columns: List<ColumnSelection>, visible: Set<Long>?,
    selected: Set<Pair<String, String>>): Set<Pair<String, String>> =
    columns.filter { visible == null || it.column.id in visible }.flatMap { it.keys }.toSet().intersect(selected)
