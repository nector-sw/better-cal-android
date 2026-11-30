package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import at.sw.bettercalendarm365.R
import java.time.LocalDate

@Composable internal fun DayMenu(day: LocalDate, dismiss: () -> Unit, create: (Boolean) -> Unit, open: () -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 4.dp) {
            Column(Modifier.widthIn(min = 240.dp).padding(vertical = 8.dp)) {
                Text(dateLabel(day, LocalConfiguration.current.locales[0]), Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.titleSmall)
                DropdownMenuItem({ Text(stringResource(R.string.new_event)) }, { create(false) })
                DropdownMenuItem({ Text(stringResource(R.string.new_all_day)) }, { create(true) })
                DropdownMenuItem({ Text(stringResource(R.string.open_day)) }, open)
            }
        }
    }
}
