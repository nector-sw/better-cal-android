package at.sw.bettercalendarm365.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import at.sw.bettercalendarm365.data.*

internal enum class CalendarLayoutMode { Top, Dock }

internal class UiSettings(private val prefs: SharedPreferences, legacyConfirm: Boolean) {
    var mode by mutableStateOf(if (prefs.getString("layout", null) == "dock") CalendarLayoutMode.Dock else CalendarLayoutMode.Top)
        private set
    var continuousMonth by mutableStateOf(prefs.getBoolean("continuous_month", true))
        private set
    var confirm by mutableStateOf(prefs.getBoolean("confirm", legacyConfirm))
        private set
    var hiddenIds by mutableStateOf(prefs.hiddenColumnIds())
        private set

    fun migrateVisibleColumns(ids: Set<Long>) {
        val legacy = prefs.getStringSet("visible_columns", null) ?: return
        hideColumns(ids - legacy.mapNotNull(String::toLongOrNull).toSet())
    }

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
    fun hideColumns(ids: Set<Long>) {
        hiddenIds = ids
        prefs.edit().remove("visible_columns").putStringSet("hidden_columns", ids.map(Long::toString).toSet()).apply()
    }
}

internal fun SharedPreferences.hiddenColumnIds() =
    getStringSet("hidden_columns", null).orEmpty().mapNotNull(String::toLongOrNull).toSet()

internal fun visibleColumnIds(all: Set<Long>, hidden: Set<Long>) = (all - hidden).ifEmpty { all }

@Composable internal fun rememberUiSettings(): UiSettings {
    val context = LocalContext.current
    val legacy = editorPrefs()
    return remember(context) { UiSettings(context.getSharedPreferences("ui_settings", Context.MODE_PRIVATE),
        legacy.getBoolean("confirm", true)) }
}

internal fun gridColumns(columns: List<ColumnSelection>, visible: Set<Long>, selected: Set<Pair<String, String>>,
    unfiledName: String): List<ColumnSelection> = buildList {
    addAll(columns.filter { it.column.id in visible })
    val unfiled = selected - columns.flatMap { it.keys }.toSet()
    if (unfiled.isNotEmpty()) {
        val column = CalendarColumn(-2, unfiledName, columns.size)
        add(ColumnSelection(column, unfiled.map { ColumnMember(column.id, it.first, it.second) }))
    }
}

internal fun columnCreateTarget(column: ColumnSelection, calendars: List<CalendarRow>): Pair<String, String>? {
    val members = column.keys
    return calendars.firstOrNull { it.selected && it.canEdit && it.accountKey to it.id in members }?.let { it.accountKey to it.id }
}
