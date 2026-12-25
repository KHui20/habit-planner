package com.kyle.planner.android

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** A reminder is due, or the daily top-up: show what still stands, then fill the alarm window again. */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) = inBackground {
        val app = context.applicationContext
        val env = Env.getIfCurrent(app) ?: return@inBackground
        if (intent.action == ACTION_REMIND) {
            val item = intent.getStringExtra(EXTRA_ITEM) ?: return@inBackground
            val date = intent.getStringExtra(EXTRA_DATE)?.let { LocalDate.parse(it) } ?: return@inBackground
            val fireAt = Instant.fromEpochMilliseconds(intent.getLongExtra(EXTRA_FIRE_AT, 0L))
            env.planning.reminders
                .notice(item, date, fireAt)
                ?.let { ReminderNotifications.show(app, it) }
        }
        ReminderWork.reschedule(app, env)
    }

    companion object {
        const val ACTION_REMIND = "com.kyle.planner.action.REMIND"
        const val ACTION_TOP_UP = "com.kyle.planner.action.REMINDER_TOP_UP"
        const val EXTRA_ITEM = "item"
        const val EXTRA_DATE = "date"
        const val EXTRA_FIRE_AT = "fire_at"
    }
}

/**
 * What loses alarms or moves them: a restart, an update of the app, a change of the clock or the time zone, and exact
 * alarms being allowed. (A change of the day-start setting is made in the app and reaches the alarms from there.)
 */
class ReminderSystemReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action !in ACTIONS) return
        inBackground {
            val app = context.applicationContext
            Env.getIfCurrent(app)?.let { ReminderWork.reschedule(app, it) }
        }
    }

    private companion object {
        // a plain string compiled in; older phones never send it
        @SuppressLint("InlinedApi")
        val ACTIONS =
            setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            )
    }
}

/** Keeps the receiver's process alive while [block] runs off the main thread. */
private fun BroadcastReceiver.inBackground(block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
        try {
            ReminderWork.quietly(block)
        } finally {
            pending.finish()
        }
    }
}
