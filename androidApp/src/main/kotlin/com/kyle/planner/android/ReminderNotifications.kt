package com.kyle.planner.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.kyle.planner.planning.ReminderNotice
import com.kyle.planner.planning.ShownReminders
import com.kyle.planner.ui.REMINDER_CHANNEL_ID
import com.kyle.planner.ui.model.ReminderMessages

/** The notification of one reminder. On a locked screen that hides private content it says only "Reminder". */
internal object ReminderNotifications {
    private const val ID = 0

    fun show(
        context: Context,
        notice: ReminderNotice,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val channel = NotificationChannel(REMINDER_CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_HIGH)
        channel.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        manager.createNotificationChannel(channel)
        val hidden =
            Notification
                .Builder(context, REMINDER_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_reminder)
                .setContentTitle("Reminder")
                .build()
        val notification =
            Notification
                .Builder(context, REMINDER_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_reminder)
                .setContentTitle(notice.title)
                .setContentText(ReminderMessages.body(notice))
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(hidden)
                .build()
        // tagged with the line, so that a line has one notification and it can be found again
        manager.notify(notice.reminder.key, ID, notification)
    }

    /** The reminders now on screen, as the system lists them: they outlive the app's process. */
    fun shown(context: Context): ShownReminders {
        val manager = context.getSystemService(NotificationManager::class.java)
        return object : ShownReminders {
            override fun keys() = manager.activeNotifications.filter { it.id == ID }.mapNotNull { it.tag }

            override fun dismiss(key: String) = manager.cancel(key, ID)
        }
    }

    /** Like tapping the launcher icon: brings the app forward, or starts it. */
    private fun openApp(context: Context): PendingIntent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(context, MainActivity::class.java)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
