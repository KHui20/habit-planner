package com.kyle.planner.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo

/** The notification channel of reminders (made by the app before it first notifies). */
const val REMINDER_CHANNEL_ID = "reminders"

@Composable
actual fun rememberReminderPlatform(): ReminderPlatform? {
    val context = LocalContext.current
    val waiting = remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            waiting.value?.invoke(!notificationsBlocked(context))
            waiting.value = null
        }
    // what is allowed is read again each time the window gets the focus back, as from the phone's settings
    val focused = LocalWindowInfo.current.isWindowFocused
    return remember(context, focused) {
        object : ReminderPlatform {
            override val notificationsBlocked = notificationsBlocked(context)
            override val exactAlarmsBlocked = exactAlarmsBlocked(context)

            override fun requestNotifications(onResult: (Boolean) -> Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    waiting.value = onResult
                    ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onResult(!notificationsBlocked(context))
                }
            }

            override fun openNotificationSettings() {
                open(
                    context,
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            }

            override fun openExactAlarmSettings() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val app = Uri.parse("package:" + context.packageName)
                    open(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
                }
            }
        }
    }
}

/** Off for the app as a whole, or for the reminder channel. */
private fun notificationsBlocked(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(REMINDER_CHANNEL_ID)
    return !manager.areNotificationsEnabled() || channel?.importance == NotificationManager.IMPORTANCE_NONE
}

private fun exactAlarmsBlocked(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

/** A phone without that settings page gets nothing rather than a crash. */
private fun open(
    context: Context,
    intent: Intent,
) {
    runCatching { context.startActivity(intent) }
}
