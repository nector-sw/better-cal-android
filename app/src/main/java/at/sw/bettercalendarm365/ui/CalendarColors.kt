package at.sw.bettercalendarm365.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import at.sw.bettercalendarm365.data.CalendarRepository
import at.sw.bettercalendarm365.data.CalendarRow
import at.sw.bettercalendarm365.data.Entry

private val palette = listOf(0xff4f6bed, 0xffe07b1f, 0xff8c55d6, 0xff2e9d4f, 0xffd0498f,
    0xff14988f, 0xffd23f3f, 0xffb8960b, 0xff94643c, 0xff2f7fd8).map(::Color)
private val extendedPalette = palette + listOf(0xff1f4e9c, 0xffa3591a, 0xff5c3d99, 0xff3d7a1f,
    0xff8f1f5c, 0xff1f7a7a, 0xff9c2a2a, 0xff6b6b1f).map(::Color)

// Room supplies the complete list in stable account/default/name/id order, including hidden calendars.
internal fun assignCalendarColors(rows: List<CalendarRow>): Map<Pair<String, String>, Color> {
    val result = mutableMapOf<Pair<String, String>, Color>()
    val used = mutableSetOf<Color>()
    var cursor = 0
    rows.groupBy { it.accountKey }.values.forEachIndexed { index, group ->
        val earlier = used.toSet()
        val colors = if (index == 0) palette else extendedPalette
        for (row in group) {
            val color = calendarTint(row.color) ?: continue
            if (color !in earlier) {
                result[row.accountKey to row.id] = color
                used.add(color)
            }
        }
        for (row in group) {
            val key = row.accountKey to row.id
            if (key in result) continue
            val offset = colors.indices.firstOrNull { colors[(cursor + it) % colors.size] !in used }
                ?: colors.indices.firstOrNull { colors[(cursor + it) % colors.size] !in earlier } ?: 0
            val next = (cursor + offset) % colors.size
            result[key] = colors[next]
            used.add(colors[next])
            cursor = (next + 1) % colors.size
        }
    }
    return result
}

private val LocalCalendarColors = compositionLocalOf<Map<Pair<String, String>, Color>> { emptyMap() }

@Composable internal fun CalendarColors(repository: CalendarRepository, content: @Composable () -> Unit) {
    val rows by repository.allCalendars.collectAsStateWithLifecycle(emptyList())
    CompositionLocalProvider(LocalCalendarColors provides remember(rows) { assignCalendarColors(rows) }, content = content)
}

@Composable internal fun tint(value: String?, key: Pair<String, String>): Color =
    LocalCalendarColors.current[key] ?: calendarTint(value) ?: MaterialTheme.colorScheme.primary

@Composable internal fun tint(row: CalendarRow) = tint(row.color, row.accountKey to row.id)
@Composable internal fun tint(row: Entry) = tint(row.color, row.event.accountId to row.event.calendarId)

internal fun barTextColor(background: Color) = if (background.luminance() > .179f) Color.Black else Color.White
