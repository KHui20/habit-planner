package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlin.time.Duration
import kotlin.time.Instant

/** Builds the Today / day view from a [PlanningData] snapshot. */
object DayPlanner {
    fun plan(
        data: PlanningData,
        date: LocalDate,
        today: LocalDate,
        now: Instant,
    ): DayPlan {
        val dayStart = data.settings.dayStart
        val lines = Entries.on(data, date).map { line(data, it, today, now) }
        val (timed, untimed) = lines.partition { it.start != null }
        return DayPlan(
            date,
            today,
            data.cascadeOn(date),
            timed.sortedWith(compareBy({ TimeMath.startMinute(it.occurrence, dayStart) }, { it.sortKey }, { it.item.id })),
            untimed.sortedWith(compareBy({ it.sortKey }, { it.item.id })),
            if (date == today) missedTasks(data, today, now) else emptyList(),
        )
    }

    fun line(
        data: PlanningData,
        entry: PlanEntry,
        today: LocalDate,
        now: Instant,
    ): DayLine {
        val quota = entry.quotaTarget?.let { Quota(Stats.doneInWeek(data, entry.item.id, entry.date), it) }
        val open = entry.occurrence.status == OccurrenceStatus.OPEN
        return DayLine(
            entry.item,
            entry.occurrence,
            !entry.stored,
            open && entry.date < today && quota == null,
            breadcrumb(data, entry.item),
            progress(data, entry.item, entry.date),
            timer(data, entry.occurrence, now),
            quota,
            Series.repeatsOn(data.schedulesByItem[entry.item.id].orEmpty(), entry.date),
        )
    }

    /** Today's Missed: stored open tasks from earlier days (recurring misses show on their own day, D3). */
    private fun missedTasks(
        data: PlanningData,
        today: LocalDate,
        now: Instant,
    ): List<DayLine> =
        data.openOccurrences
            .filter { it.date < today }
            .mapNotNull { occ ->
                data.itemsById[occ.itemId]
                    ?.takeIf { it.kind == ItemKind.TASK && !it.archived }
                    ?.let { line(data, Entries.storedEntry(data, it, occ), today, now) }
            }.sortedWith(compareBy({ it.occurrence.date }, { it.sortKey }, { it.item.id }))

    /** project > parent > ... > item's parent, as breadcrumb parts (the item itself is not included). */
    fun breadcrumb(
        data: PlanningData,
        item: Item,
    ): List<Crumb> {
        val ancestors = ancestors(data, item)
        val projectId = (listOf(item) + ancestors).firstNotNullOfOrNull { it.projectId }
        val project = projectId?.let { data.projectsById[it] }?.let { Crumb(it.id, it.name, true) }
        return listOfNotNull(project) + ancestors.reversed().map { Crumb(it.id, it.title, false) }
    }

    /** k/n of the item's live sub-items done on [date]; null when it has none. */
    fun progress(
        data: PlanningData,
        item: Item,
        date: LocalDate,
    ): Progress? {
        val children = (data.childrenByParent[item.id] ?: emptyList()).filter { !it.archived }
        if (children.isEmpty()) return null
        val done =
            children.count { child ->
                if (child.kind == ItemKind.TASK) {
                    child.id in data.doneItemIds
                } else {
                    data.storedOn(date)[child.id]?.status == OccurrenceStatus.DONE
                }
            }
        return Progress(done, children.size)
    }

    private fun timer(
        data: PlanningData,
        occurrence: Occurrence,
        now: Instant,
    ): TimerState {
        val entries = data.entriesByOccurrence[occurrence.id] ?: emptyList()
        val running = entries.lastOrNull { it.running }
        val total = entries.fold(Duration.ZERO) { sum, e -> sum + e.duration(now) }
        val closed = entries.filter { it != running }.fold(Duration.ZERO) { sum, e -> sum + e.duration(now) }
        return TimerState(running?.id, running?.startedAt, total, closed)
    }

    /** Parents, nearest first; stops at a repeat (cycle-safe). */
    private fun ancestors(
        data: PlanningData,
        item: Item,
    ): List<Item> {
        val seen = mutableSetOf(item.id)
        return generateSequence(item) { it.parentId?.let { parent -> data.itemsById[parent] } }
            .drop(1)
            .takeWhile { seen.add(it.id) }
            .toList()
    }
}
