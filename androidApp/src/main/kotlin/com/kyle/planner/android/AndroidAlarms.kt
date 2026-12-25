package com.kyle.planner.android

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.kyle.planner.planning.AlarmPort
import com.kyle.planner.planning.Reminder
import com.kyle.planner.planning.ReminderRegistry
import kotlin.time.Instant

private const val PREFS = "reminder_alarms"
private const val SCHEDULED = "scheduled"
private const val SCHEME = "planner-reminder"

/**
 * [AlarmPort] over [AlarmManager]: one alarm per line, told apart by its data URI, so that setting it again replaces
 * it. The system keeps no list an app can read, so the set alarms are remembered in SharedPreferences.
 */
internal class AndroidAlarms(
    private val context: Context,
) : AlarmPort,
    ReminderRegistry {
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun load(): List<Reminder> = prefs.getStringSet(SCHEDULED, null).orEmpty().mapNotNull(Reminder::decodeOrNull)

    @SuppressLint("ApplySharedPref", "UseKtx") // no androidx.core here, and the write must precede the alarms
    override fun save(reminders: List<Reminder>) {
        // on disk before the next step: called off the main thread
        prefs.edit().putStringSet(SCHEDULED, reminders.mapTo(HashSet()) { it.encode() }).commit()
    }

    /** Exact when the phone allows it, else as close as it allows (Settings then says reminders may be late). */
    override fun set(reminder: Reminder) {
        val intent =
            line(reminder.key)
                .putExtra(ReminderAlarmReceiver.EXTRA_ITEM, reminder.itemId)
                .putExtra(ReminderAlarmReceiver.EXTRA_DATE, reminder.date.toString())
                .putExtra(ReminderAlarmReceiver.EXTRA_FIRE_AT, reminder.fireAt.toEpochMilliseconds())
        val alarm = PendingIntent.getBroadcast(context, 0, intent, FLAGS)
        val at = reminder.fireAt.toEpochMilliseconds()
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
        // one alarm that the system refuses (its limit, a permission just withdrawn) must not lose the others
        val set = exact && runCatching { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm) }.isSuccess
        if (!set) runCatching { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm) }
    }

    override fun cancel(key: String) {
        val alarm = PendingIntent.getBroadcast(context, 0, line(key), FLAGS or PendingIntent.FLAG_NO_CREATE) ?: return
        manager.cancel(alarm)
        alarm.cancel()
    }

    override fun setTopUp(at: Instant) {
        val alarm = PendingIntent.getBroadcast(context, 0, topUp(), FLAGS)
        runCatching { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilliseconds(), alarm) }
    }

    override fun cancelTopUp() {
        val alarm = PendingIntent.getBroadcast(context, 0, topUp(), FLAGS or PendingIntent.FLAG_NO_CREATE) ?: return
        manager.cancel(alarm)
        alarm.cancel()
    }

    private fun line(key: String) =
        Intent(context, ReminderAlarmReceiver::class.java)
            .setAction(ReminderAlarmReceiver.ACTION_REMIND)
            .setData(Uri.fromParts(SCHEME, key, null))

    private fun topUp() = Intent(context, ReminderAlarmReceiver::class.java).setAction(ReminderAlarmReceiver.ACTION_TOP_UP)

    private companion object {
        const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
