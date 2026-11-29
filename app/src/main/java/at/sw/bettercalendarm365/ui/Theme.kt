package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Composable
fun CalendarTheme(dark: Boolean = isSystemInDarkTheme(), dynamic: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = when {
        dynamic && dark -> dynamicDarkColorScheme(context)
        dynamic -> dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFF8BDBCA), secondaryContainer = Color(0xFF254C46))
        else -> lightColorScheme(primary = Color(0xFF006B5D), secondaryContainer = Color(0xFFCDECE4))
    }
    MaterialTheme(colorScheme = colors, content = content)
}
