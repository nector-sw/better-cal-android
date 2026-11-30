package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import at.sw.bettercalendarm365.R

@Composable internal fun SettingsScreen(settings: UiSettings = rememberUiSettings(), extraSections: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.appearance), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            for (mode in CalendarLayoutMode.entries) {
                val checked = mode == settings.mode
                Row(Modifier.fillMaxWidth().selectable(checked, role = Role.RadioButton, onClick = { settings.chooseMode(mode) })
                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(checked, null)
                    Text(stringResource(if (mode == CalendarLayoutMode.Top) R.string.layout_top else R.string.layout_dock),
                        Modifier.padding(start = 12.dp))
                }
            }
        }
        Toggle(R.string.continuous_month, settings.continuousMonth, change = settings::scrollMonths)
        HorizontalDivider()
        Toggle(R.string.confirm_setting, settings.confirm, change = settings::confirmMail)
        extraSections()
    }
}
