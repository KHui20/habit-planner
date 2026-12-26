package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.OccurrenceId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The platform's alarms. Setting a line's alarm again replaces it. */
interface AlarmPort {
    fun set(reminder: Reminder)

    fun cancel(key: String)

    /** The alarm that shows nothing and only makes the app schedule again. */
    fun setTopUp(at: Instant)

    fun cancelTopUp()
}

/** What the platform remembers of the alarms it has set, so that stale ones can be cancelled. */
interface ReminderRegistry {
    fun load(): List<Reminder>

    fun save(reminders: List<Reminder>)
}

/** The reminder notifications on screen, each known by its line's key. */
interface ShownReminders {
    fun keys(): List<String>

    fun dismiss(key: String)
}

/** What a notification says. */
data class ReminderNotice(
    val reminder: Reminder,
    val title: String,
    val start: LocalTime,
    val minutesBefore: Int,
)

/** Keeps the platform's alarms in step with the database. Reads only: scheduling never writes a row. */
class ReminderService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    private val clock = planner.dayClock
    private val mutex = Mutex()

    /** Emits at the start and after every change to what reminders depend on (items, rules, lines, settings). */
    fun observeChanges(): Flow<Unit> = store.observeChanges()

    /** Makes [alarms] what [Reminders.plan] says they should be now. Safe to call at any time and more than once. */
    suspend fun reschedule(
        alarms: AlarmPort,
        registry: ReminderRegistry,
    ) = mutex.withLock {
        withContext(planner.context) {
            val now = clock.now()
            val data = load(now)
            val previous = registry.load()
            val plan = Reminders.plan(previous, data, now, clock.zone(data.settings))
            // remembered before it is set, so that a process killed in between leaves no alarm that nothing knows of
            registry.save((plan.set + previous).distinctBy { it.key })
            plan.cancel.forEach(alarms::cancel)
            plan.set.forEach(alarms::set)
            registry.save(plan.set + plan.keep)
            // with no reminder switched on there is nothing to wake up for
            if (data.items.any { it.reminderMinutesBefore != null }) alarms.setTopUp(now + TOP_UP) else alarms.cancelTopUp()
        }
    }

    /** Removes from the screen the notifications that [Reminders.outdated] names. Reads only, like [reschedule]. */
    suspend fun dismissOutdated(shown: ShownReminders) =
        mutex.withLock {
            withContext(planner.context) {
                val keys = shown.keys()
                val dates = keys.mapNotNull { OccurrenceId.parseOrNull(it)?.second }
                if (dates.isNotEmpty()) {
                    Reminders.outdated(keys, store.loadRange(dates.min(), dates.max())).forEach(shown::dismiss)
                }
            }
        }

    /**
     * What to show for the alarm of [itemId] on [date] that was set for [fireAt]; null when it no longer stands (the
     * line was ticked, skipped, moved, re-timed or deleted, its reminder changed, its week's quota has been met, or it
     * arrives far too late).
     */
    suspend fun notice(
        itemId: String,
        date: LocalDate,
        fireAt: Instant,
    ): ReminderNotice? =
        withContext(planner.context) {
            val now = clock.now()
            // the whole week, for the quota
            val (from, to) = weekOf(date)
            val data = store.loadRange(from, to)
            // the line as it is now: a reminder exists only if it is open, timed and its item still reminds
            val reminder = Reminders.on(data, itemId, date, clock.zone(data.settings))
            val inTime = now >= fireAt - EARLY && now - fireAt <= Reminders.MAX_LATE
            reminder?.takeIf { it.fireAt == fireAt && inTime }?.let { noticeOf(data, it) }
        }

    private fun noticeOf(
        data: PlanningData,
        reminder: Reminder,
    ): ReminderNotice? {
        val entry = Entries.of(data, reminder.itemId, reminder.date)
        val start = entry?.start
        val before = entry?.item?.reminderMinutesBefore
        return if (entry == null || start == null || before == null) {
            null
        } else {
            ReminderNotice(reminder, entry.item.title, start, before)
        }
    }

    private fun load(now: Instant): PlanningData {
        val settings = store.settings()
        val (first, last) = Reminders.window(settings, now, clock.zone(settings))
        // whole weeks: a quota counts ticks from before the first day looked at
        val (from, to) = windowOf(first, last)
        return store.loadRange(from, to)
    }

    private companion object {
        /** The alarm that keeps the window filled when the app is not opened and nothing rings. */
        val TOP_UP = 1.days

        /** A platform may deliver a moment early. */
        val EARLY = 1.minutes
    }
}
