package at.sw.bettercalendarm365.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.LifecycleResumeEffect
import at.sw.bettercalendarm365.R
import at.sw.bettercalendarm365.reminders.*
import kotlinx.coroutines.launch

@Composable
internal fun AskForReminders(signedIn: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        scope.launch { reconcileReminders(context) }
    }
    LaunchedEffect(signedIn) {
        if (signedIn && context.remindersEnabled && !context.reminderSettings.getBoolean("asked", false) &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            context.reminderSettings.edit().putBoolean("asked", true).apply()
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
internal fun ReminderSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(context.remindersEnabled) }
    var allowed by remember { mutableStateOf(context.notificationsAllowed()) }
    val alarms = context.getSystemService(AlarmManager::class.java)!!
    var exact by remember { mutableStateOf(alarms.canScheduleExactAlarms()) }
    LifecycleResumeEffect(Unit) {
        allowed = context.notificationsAllowed()
        exact = alarms.canScheduleExactAlarms()
        scope.launch { reconcileReminders(context, rearm = true) }
        onPauseOrDispose {}
    }
    Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = {
        enabled = it
        scope.launch { context.setRemindersEnabled(it) }
    }), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.show_reminders), Modifier.weight(1f))
        Switch(enabled, null)
    }
    if (!allowed) {
        Text(stringResource(R.string.notifications_blocked))
        TextButton(onClick = {
            val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
            if (!context.getSystemService(android.app.NotificationManager::class.java)!!.areNotificationsEnabled())
                intent.action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
            context.startActivity(intent)
        }) { Text(stringResource(R.string.notification_settings)) }
    }
    if (!exact) {
        Text(stringResource(R.string.alarms_blocked))
        TextButton(onClick = {
            val uri = Uri.fromParts("package", context.packageName, null)
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri)
            try { context.startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            }
        }) { Text(stringResource(R.string.alarm_settings)) }
    }
}
