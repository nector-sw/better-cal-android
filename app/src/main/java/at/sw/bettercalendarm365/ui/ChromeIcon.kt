package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R

/** Single-colour navigation icons drawn in a 24-unit viewport. */
@Composable internal fun ChromeIcon(label: Int, modifier: Modifier = Modifier.size(20.dp)) {
    val data = when (label) {
        R.string.menu -> "M3 5h18 M3 12h18 M3 19h18"
        R.string.back -> "M20 12H4 M11 5l-7 7 7 7"
        R.string.refresh -> "M20 5v5h-5 M20 10a8 8 0 1 0 0 6"
        R.string.edit_column -> "M4 16l12-12 4 4L8 20l-5 1z M14 6l4 4"
        R.string.agenda -> "M8 5h13 M8 12h13 M8 19h13 M3 5h1 M3 12h1 M3 19h1"
        R.string.day -> "M4 5h16v16H4z M4 10h16 M8 3v4 M16 3v4"
        R.string.week -> "M3 5h18v15H3z M9 5v15 M15 5v15"
        R.string.month -> "M3 5h18v15H3z M3 10h18 M3 15h18 M9 10v10 M15 10v10"
        R.string.people_section -> "M4 20v-2a5 5 0 0 1 10 0v2 M9 4a3 3 0 1 1 0 6a3 3 0 1 1 0-6 M16 5a3 3 0 0 1 0 6 M17 14q4 0 4 6"
        R.string.reminders -> "M5 17q2-2 2-7a5 5 0 0 1 10 0q0 5 2 7z M10 20q2 3 4 0"
        R.string.accounts -> "M12 2a10 10 0 1 1 0 20a10 10 0 0 1 0-20 M12 6a3 3 0 1 1 0 6a3 3 0 1 1 0-6 M5 19q7-10 14 0"
        R.string.diagnostics -> "M2 12h5l3-7 4 14 3-7h5"
        R.string.free_busy -> "M12 2a10 10 0 1 1 0 20a10 10 0 0 1 0-20 M12 6v6l4 2"
        R.string.settings -> "M3 6h7 M15 6h6 M10 3v6h5V3z M3 17h12 M19 17h2 M15 14v6h4v-6z"
        else -> "M3 5h18v15H3z M10 5v15"
    }
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    val ink = LocalContentColor.current
    Canvas(modifier) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            drawPath(path, ink, style = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
