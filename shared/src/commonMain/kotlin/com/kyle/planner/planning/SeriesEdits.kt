package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.SeriesValues
import kotlinx.datetime.LocalDate

/** What a change to a series writes: the item, the new and changed periods and the changed lines. */
internal data class SeriesRows(
    val item: Item,
    val schedules: List<Schedule>,
    val lines: List<Occurrence>,
)

/**
 * The rules of a change to many days of a series (D70). Removed and "Moved to" lines are never touched. The item ends
 * up with the newest values; periods before the change keep the old ones as their own.
 */
internal object SeriesEdits {
    /**
     * [change] for every day from [from] on, or for every day when [from] is null. Ticked lines keep their time and
     * length, as does the line of [placed], whose time the day's placement has set already.
     */
    fun change(
        rows: SeriesRows,
        change: SeriesValues,
        from: LocalDate?,
        placed: LocalDate?,
        newId: () -> String,
    ): SeriesRows {
        val old = change.currentIn(rows.item)
        val periods = if (from == null) rows.schedules else Series.splitAt(rows.schedules, from, newId)
        val schedules =
            periods.map { period ->
                val earlier = from != null && period.endDate.let { it != null && it < from }
                period.copy(values = if (earlier) period.values.orElse(old) else period.values.without(change))
            }
        val lines =
            rows.lines.filter { it.isOpenToChange() }.map { line ->
                when {
                    from == null || line.date >= from -> {
                        val timed = line.status != OccurrenceStatus.DONE && line.date != placed
                        val cleared = line.copy(values = line.values.without(change))
                        if (timed) cleared.retimed(change) else cleared
                    }
                    // an earlier line that no period covers would follow the item: it keeps the old values itself
                    periods.none { it.covers(line.date) } -> line.copy(values = line.values.orElse(old.withoutTime))
                    else -> line
                }
            }
        return SeriesRows(change.applyTo(rows.item), schedules - rows.schedules.toSet(), lines - rows.lines.toSet())
    }

    /**
     * The periods after giving the series [rule] from [from] on, or on every day when [from] is null; a null [rule]
     * is "Once". Only the new and changed ones are returned.
     */
    fun setRule(
        rows: SeriesRows,
        rule: Recurrence?,
        from: LocalDate?,
        newId: () -> String,
    ): List<Schedule> {
        val periods = rows.schedules
        val after =
            when {
                from == null -> periods.map { if (rule == null) it.copy(deleted = true) else it.copy(rule = rule) }
                rule == null -> Series.endBefore(periods, from)
                else -> {
                    val split = Series.splitAt(periods, from, newId)
                    val first = split.filter { it.startDate >= from }.minByOrNull { it.startDate }
                    if (first == null) {
                        split + Schedule(newId(), rows.item.id, rule, from)
                    } else {
                        split.map {
                            when {
                                it.startDate < from -> it
                                it.id == first.id -> it.copy(rule = rule, startDate = from)
                                else -> it.copy(rule = rule)
                            }
                        }
                    }
                }
            }
        return after - periods.toSet()
    }

    /**
     * The unticked lines from [from] on (all when null) that are there because of the old rule and have no day in the
     * new one: they go with the old rule. Ticked ones stay.
     */
    fun dropped(
        lines: List<Occurrence>,
        before: List<Schedule>,
        changed: List<Schedule>,
        from: LocalDate?,
    ): List<Occurrence> {
        val ids = changed.mapTo(mutableSetOf()) { it.id }
        val after = before.filter { it.id !in ids } + changed
        return lines.filter { line ->
            line.isOpenToChange() &&
                line.status != OccurrenceStatus.DONE &&
                (from == null || line.date >= from) &&
                before.any { Recurrences.occursOn(it, line.date) } &&
                after.none { Recurrences.occursOn(it, line.date) }
        }
    }

    private fun Occurrence.isOpenToChange(): Boolean = !removed && status != OccurrenceStatus.MOVED

    private fun Schedule.covers(date: LocalDate): Boolean = !deleted && date >= startDate && endDate.let { it == null || date <= it }

    private fun Occurrence.retimed(change: SeriesValues): Occurrence {
        val start = if (change.start != null) change.start.value else plannedStart
        return copy(
            plannedStart = start,
            plannedMinutes = if (change.minutes != null) change.minutes.value else plannedMinutes,
            startDayOffset = if (start == plannedStart) startDayOffset else 0,
        )
    }
}
