package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** Completion %, habit streaks and quota counting (behaviour-rules section 8). */
object Stats {
    private const val DAYS_PER_WEEK = Recurrences.DAYS_PER_WEEK

    /**
     * Done / missed / skipped for top-level, non-quota lines from [from] to [to]. A line is missed when it is still OPEN
     * on a day before [today] (so today is never judged); sub-items count only through their parent's k/n (D12).
     */
    fun completion(
        data: PlanningData,
        from: LocalDate,
        to: LocalDate,
        today: LocalDate,
    ): Completion = completionOf(data, from.datesTo(to).flatMap { Entries.on(data, it) }, today)

    /** [completion] of lines already looked up (the calendar has them per day). */
    fun completionOf(
        data: PlanningData,
        entries: List<PlanEntry>,
        today: LocalDate,
    ): Completion {
        val judged =
            entries
                .filter { it.quotaTarget == null && isTopLevel(data, it.item) }
                .map { it.occurrence.status to it.date }
        return Completion(
            done = judged.count { it.first == OccurrenceStatus.DONE },
            missed = judged.count { (status, date) -> status == OccurrenceStatus.OPEN && date < today },
            skipped = judged.count { it.first == OccurrenceStatus.SKIPPED },
        )
    }

    /** Weeks for quota (times-per-week) habits, days for everything else. */
    fun streak(
        data: PlanningData,
        item: Item,
        today: LocalDate,
    ): Streak {
        val quota = (data.schedulesByItem[item.id] ?: emptyList()).any { it.rule is Recurrence.TimesPerWeek }
        return if (quota) Streak(weekStreak(data, item, today), StreakUnit.WEEKS) else Streak(dayStreak(data, item, today), StreakUnit.DAYS)
    }

    /** DONE lines for [itemId] in the ISO week of [date]. */
    fun doneInWeek(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
    ): Int = date.isoWeekStart().datesTo(date.isoWeekEnd()).count { data.storedOn(it)[itemId]?.status == OccurrenceStatus.DONE }

    /** Consecutive DONE days back from [today]; an open line today does not break it, a skipped day does not count against it (A23). */
    private fun dayStreak(
        data: PlanningData,
        item: Item,
        today: LocalDate,
    ): Int {
        val earliest = earliestDate(data, item) ?: return 0
        var count = 0
        for (date in generateSequence(today) { it.minus(1, DateTimeUnit.DAY) }.takeWhile { it >= earliest }) {
            when (Entries.of(data, item.id, date)?.occurrence?.status) {
                OccurrenceStatus.DONE -> count++
                OccurrenceStatus.OPEN -> if (date < today) return count
                else -> Unit
            }
        }
        return count
    }

    /** Consecutive weeks (Monday-Sunday) with the quota met; the current week may still be in progress. */
    private fun weekStreak(
        data: PlanningData,
        item: Item,
        today: LocalDate,
    ): Int {
        val earliest = earliestDate(data, item)?.isoWeekStart()
        val n = (Entries.scheduleOn(data, item.id, today)?.rule as? Recurrence.TimesPerWeek)?.n
        if (earliest == null || n == null) return 0
        val current = today.isoWeekStart()
        var count = 0
        for (week in generateSequence(current) { it.minus(DAYS_PER_WEEK, DateTimeUnit.DAY) }.takeWhile { it >= earliest }) {
            // deleted days do not count against the week: it cannot ask for more days than are left (D69)
            val target = minOf(n, DAYS_PER_WEEK - week.datesTo(week.isoWeekEnd()).count { item.id in data.removedOn(it) })
            if (target > 0 && doneInWeek(data, item.id, week) >= target) {
                count++
            } else if (target > 0 && week < current) {
                break
            }
        }
        return count
    }

    private fun earliestDate(
        data: PlanningData,
        item: Item,
    ): LocalDate? {
        val starts = (data.schedulesByItem[item.id] ?: emptyList()).map { it.startDate }
        val stored = data.occurrences.filter { it.itemId == item.id }.map { it.date }
        return (starts + stored).minOrNull()
    }

    /** True unless the item's parent exists (a subtask whose parent is gone counts as top level, D18). */
    fun isTopLevel(
        data: PlanningData,
        item: Item,
    ): Boolean = item.parentId?.let { data.itemsById[it] } == null

    fun streakItems(data: PlanningData): List<Item> = data.items.filter { it.kind == ItemKind.HABIT && !it.archived }
}
