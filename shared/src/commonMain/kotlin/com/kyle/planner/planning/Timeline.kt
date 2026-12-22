package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.PushedLine
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * The one placement function (D15): every path that puts a line on a day (add, copy, snooze, move to date, add
 * to day) goes through [place]. Cascade ON repacks lines with no overlaps; OFF edits only the line itself.
 */
object Timeline {
    private const val MIN_OCCUPANCY = 1

    /** Sets (or clears, when [start] is null) the time frame of [itemId] on [date]; returns every occurrence that changed. */
    fun setTimeFrame(
        data: PlanningData,
        date: LocalDate,
        itemId: String,
        start: LocalTime?,
        minutes: Int?,
    ): List<Occurrence> {
        val day = Day(data, date)
        val entry = day.entry(itemId)
        val sameStart = start != null && start == entry.start
        val edited =
            entry.occurrence.copy(
                plannedStart = start,
                plannedMinutes = minutes,
                startDayOffset = if (sameStart) entry.occurrence.startDayOffset else 0,
            )
        if (!data.cascadeOn(date)) return changed(listOf(entry), listOf(edited))
        val slots = day.slots()
        val inTimeline = slots.any { it.id == itemId }
        val placed =
            when {
                start == null -> if (inTimeline) Cascade.remove(slots, itemId) else slots
                !inTimeline || !sameStart -> Cascade.place(slots, itemId, day.minute(start), occupancy(minutes))
                else -> Cascade.resize(slots, itemId, occupancy(minutes))
            }
        return day.apply(placed, edited)
    }

    fun resize(
        data: PlanningData,
        date: LocalDate,
        itemId: String,
        minutes: Int?,
    ): List<Occurrence> {
        val start = Day(data, date).entry(itemId).start
        return setTimeFrame(data, date, itemId, start, minutes)
    }

    /** Drag-reorder [itemId] to [index] among the day's timed lines (or among the checklist if it is untimed). */
    fun moveTo(
        data: PlanningData,
        date: LocalDate,
        itemId: String,
        index: Int,
    ): List<Occurrence> {
        val day = Day(data, date)
        val entry = day.entry(itemId)
        return when {
            entry.start == null -> moveInChecklist(day, entry, index)
            data.cascadeOn(date) -> day.apply(Cascade.move(day.slots(), itemId, index), entry.occurrence)
            else -> moveTimedAlone(day, entry, index)
        }
    }

    /** Places [requested] lines on [date]; lines for items MOVED away on that day are dropped (they refuse every write). */
    fun place(
        data: PlanningData,
        date: LocalDate,
        requested: List<Occurrence>,
    ): Placement =
        placeLines(
            data,
            date,
            requested.filter { Entries.of(data, it.itemId, date)?.occurrence?.status != OccurrenceStatus.MOVED },
        )

    fun placeLines(
        data: PlanningData,
        date: LocalDate,
        created: List<Occurrence>,
    ): Placement {
        if (!data.cascadeOn(date) || created.none { it.plannedStart != null }) return Placement(created, emptyList())
        val day = Day(data, date)
        var slots = day.slots()
        for (occ in created.filter { it.plannedStart != null }) {
            slots = Cascade.place(slots, occ.itemId, day.startOf(occ), occupancy(occ.plannedMinutes))
        }
        val startById = slots.associate { it.id to it.start }
        val placed =
            created.map { occ ->
                startById[occ.itemId]?.let { day.withStart(occ, it) } ?: occ
            }
        return Placement(placed, day.apply(slots, null))
    }

    /**
     * Undo-move on the target day: drops [removedId] and settles each untouched pushed line back to its earliest free
     * start (see behaviour-rules section 5). Lines added after the move, and lines edited since, stay put.
     */
    fun restore(
        data: PlanningData,
        date: LocalDate,
        removedId: String,
        pushed: List<PushedLine>,
    ): List<Occurrence> {
        val day = Day(data, date)
        var slots = day.slots().filter { it.id != removedId }
        val untouched =
            pushed
                .mapNotNull { p ->
                    untouched(day.byId[p.itemId], p)?.let { occ ->
                        p to day.startOf(occ.copy(plannedStart = p.start, startDayOffset = p.startDayOffset))
                    }
                }.sortedBy { it.second }
        for ((p, oldStart) in untouched) {
            slots = Cascade.settle(slots, p.itemId, oldStart)
        }
        return day.apply(slots, null)
    }

    private fun moveInChecklist(
        day: Day,
        entry: PlanEntry,
        index: Int,
    ): List<Occurrence> {
        val others = day.untimed().filter { it.item.id != entry.item.id }
        val at = index.coerceIn(0, others.size)
        val key = SortKeys.between(others.getOrNull(at - 1)?.sortKey, others.getOrNull(at)?.sortKey)
        if (key != null) return changed(listOf(entry), listOf(entry.occurrence.copy(sortKey = key)))
        val order = others.toMutableList().apply { add(at, entry) }
        return changed(order, order.zip(SortKeys.spread(order.size)) { e, k -> e.occurrence.copy(sortKey = k) })
    }

    /** Cascade OFF: the line takes the start of the line it lands on; nothing else moves. */
    private fun moveTimedAlone(
        day: Day,
        entry: PlanEntry,
        index: Int,
    ): List<Occurrence> {
        val others = day.timed().filter { it.item.id != entry.item.id }
        val at = index.coerceIn(0, others.size)
        val target = others.getOrNull(at)
        val start = if (target != null) day.startOf(target) else others.lastOrNull()?.let { day.endOf(it) } ?: day.startOf(entry)
        val sameStartBefore = others.getOrNull(at - 1)?.takeIf { target != null && day.startOf(it) == start }
        val key = if (target == null) entry.occurrence.sortKey else SortKeys.between(sameStartBefore?.sortKey, target.sortKey)
        if (key != null) {
            return changed(listOf(entry), listOf(day.withStart(entry.occurrence.copy(sortKey = key), start)))
        }
        val order = others.filter { day.startOf(it) == start }.toMutableList()
        order.add(order.indexOf(target), entry)
        val keys = SortKeys.spread(order.size)
        return changed(order, order.mapIndexed { i, e -> day.withStart(e.occurrence.copy(sortKey = keys[i]), start) })
    }

    /** Every timed line takes at least one minute (a timed item with no duration counts as 1 minute). */
    fun occupancy(minutes: Int?): Int = maxOf(MIN_OCCUPANCY, minutes ?: 0)

    /** The [after] occurrences that differ from [before] (paired by position). */
    fun changed(
        before: List<PlanEntry>,
        after: List<Occurrence>,
    ): List<Occurrence> = before.zip(after).filter { (b, a) -> b.occurrence != a }.map { it.second }

    /** One day's planned (non-MOVED) lines in logical minutes. */
    private class Day(
        val data: PlanningData,
        val date: LocalDate,
    ) {
        private val dayStart = data.settings.dayStart
        private val entries = Entries.on(data, date).filter { it.isPlanned }
        val byId: Map<String, PlanEntry> = entries.associateBy { it.item.id }

        fun entry(itemId: String): PlanEntry {
            DayEdits.checkNotMoved(data, itemId, date)
            return requireNotNull(byId[itemId]) { "item $itemId is not planned on $date" }
        }

        fun minute(time: LocalTime): Int = TimeMath.logicalMinute(time, dayStart)

        fun timed(): List<PlanEntry> =
            entries.filter { it.start != null }.sortedWith(compareBy({ startOf(it) }, { it.sortKey }, { it.item.id }))

        fun untimed(): List<PlanEntry> = entries.filter { it.start == null }.sortedWith(compareBy({ it.sortKey }, { it.item.id }))

        fun slots(): List<Slot> = timed().map { Slot(it.item.id, startOf(it), occupancy(it.minutes)) }

        fun startOf(entry: PlanEntry): Int = startOf(entry.occurrence)

        fun startOf(occurrence: Occurrence): Int = checkNotNull(TimeMath.startMinute(occurrence, dayStart))

        fun endOf(entry: PlanEntry): Int = startOf(entry) + occupancy(entry.minutes)

        fun withStart(
            occurrence: Occurrence,
            minute: Int,
        ): Occurrence = TimeMath.withStartMinute(occurrence, minute, dayStart)

        /** The day's occurrences with slot starts applied (and [edited] substituted for its line); only changed ones. */
        fun apply(
            slots: List<Slot>,
            edited: Occurrence?,
        ): List<Occurrence> {
            val startById = slots.associate { it.id to it.start }
            val after =
                entries.map { e ->
                    val base = if (e.item.id == edited?.itemId) edited else e.occurrence
                    startById[e.item.id]?.let { withStart(base, it) } ?: base
                }
            return changed(entries, after)
        }
    }
}

/** [entry]'s occurrence if it still has exactly the time frame the move pushed it to; null if it was edited since. */
fun untouched(
    entry: PlanEntry?,
    p: PushedLine,
): Occurrence? =
    entry?.occurrence?.takeIf {
        it.plannedStart == p.pushedStart && it.startDayOffset == p.pushedDayOffset && it.plannedMinutes == p.minutes
    }
