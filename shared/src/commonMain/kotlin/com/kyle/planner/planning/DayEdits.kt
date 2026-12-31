package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.time.Instant

/** Pure edit rules for one day's lines: status, add, remove, move (snooze) and Undo move, copy day / week. */
object DayEdits {
    /** A MOVED line refuses every write except Undo move (service-layer enforcement, behaviour-rules section 5). */
    fun checkNotMoved(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
    ) {
        val occurrence = Entries.of(data, itemId, date)?.occurrence ?: return
        check(occurrence.status != OccurrenceStatus.MOVED) { "This was moved to ${occurrence.movedTo}; undo the move first" }
    }

    /** The occurrence after setting [status]; a tick (DONE) sets `completed_at` to [now] in the same row. */
    fun status(
        data: PlanningData,
        item: Item,
        date: LocalDate,
        status: OccurrenceStatus,
        now: Instant,
    ): Occurrence {
        require(status != OccurrenceStatus.MOVED) { "use moveToDate to move an occurrence" }
        checkNotMoved(data, item.id, date)
        // a tick must not write over the record of a delete: only adding the item to the day brings it back
        check(item.id !in data.removedOn(date)) { "This was deleted from this day. Add it to the day again to tick it" }
        val base = Entries.of(data, item.id, date)?.occurrence ?: Entries.virtual(data, item, date)
        return base.copy(
            status = status,
            movedTo = null,
            completedAt = if (status == OccurrenceStatus.DONE) now else null,
        )
    }

    /**
     * Snooze / move to date: the original line becomes MOVED with `moved_to`, and a copy goes to [to], with [frame]
     * instead of the line's own time frame when one is given (a calendar drag to another time).
     */
    fun move(
        data: PlanningData,
        itemId: String,
        from: LocalDate,
        to: LocalDate,
        frame: TimeFrame? = null,
    ): MoveResult {
        val source = Entries.of(data, itemId, from)?.takeIf { it.isPlanned && from != to }
        val onTarget = Entries.of(data, itemId, to)
        return when {
            source == null -> MoveResult.NotOnSourceDay
            onTarget != null && !onTarget.isPlanned -> {
                val undo = onTarget.occurrence.takeIf { it.movedTo == from }?.let { undoMove(data, itemId, to) }
                if (undo != null) MoveResult.Undone(undo) else MoveResult.MovedAwayFromTarget
            }
            onTarget != null -> MoveResult.AlreadyOnTarget
            else ->
                MoveResult.Moved(
                    // completed_at stays on a ticked line: it is how Undo move knows to tick it again (D51)
                    source.occurrence.copy(status = OccurrenceStatus.MOVED, movedTo = to),
                    // it is the same line on another day, so what it had of its own goes along
                    Lines.copyTo(source.occurrence, to).copy(values = source.occurrence.values).let {
                        if (frame == null) it else it.at(frame)
                    },
                )
        }
    }

    private fun Occurrence.at(frame: TimeFrame): Occurrence =
        copy(plannedStart = frame.start, plannedMinutes = frame.minutes, startDayOffset = frame.startDayOffset)

    /**
     * Undo move of the MOVED line of [itemId] on [date]. Refused (null) unless the moved-to line is still untouched
     * (not ticked or skipped). The line comes back ticked if it was (with its completion time), else open, through
     * the placement function, and pushed lines settle back.
     */
    fun undoMove(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
    ): UndoMove? {
        val source = Entries.of(data, itemId, date)?.takeIf { it.occurrence.status == OccurrenceStatus.MOVED }
        val movedTo = source?.occurrence?.movedTo
        val target = movedTo?.let { Entries.of(data, itemId, it) }
        // one deleted on the new day is not brought back by the way
        val deleted = movedTo != null && itemId in data.removedOn(movedTo)
        val targetUntouched = !deleted && (target == null || target.occurrence.status == OccurrenceStatus.OPEN)
        if (source == null || !targetUntouched) return null
        val was = if (source.occurrence.completedAt == null) OccurrenceStatus.OPEN else OccurrenceStatus.DONE
        val reopened = source.occurrence.copy(status = was, movedTo = null, pushed = emptyList())
        val back = Timeline.placeLines(data, date, listOf(reopened))
        val restores = target?.let { Timeline.restore(data, it.date, itemId, source.occurrence.pushed) } ?: emptyList()
        return UndoMove(back.created.single(), target?.let { removal(data, itemId, it.date) }, back.shifted + restores)
    }

    /** The new occurrence for adding [item] to [date] (null if it is already planned there), at the end of the checklist. */
    fun addition(
        data: PlanningData,
        item: Item,
        date: LocalDate,
        frame: TimeFrame? = null,
    ): Occurrence? {
        checkNotMoved(data, item.id, date)
        if (Entries.of(data, item.id, date)?.isPlanned == true) return null
        val lastKey =
            Entries
                .on(data, date)
                .filter { it.isPlanned && it.occurrence.plannedStart == null }
                .maxOfOrNull { it.sortKey }
        val sortKey = SortKeys.between(lastKey, null) ?: item.sortKey
        val shown = data.itemOn(item, date)
        return Lines.create(item.id, date, frame ?: TimeFrame(shown.defaultStartTime, shown.defaultMinutes), sortKey)
    }

    /** Removing a scheduled line skips it for that day; removing an ad-hoc line tombstones it. */
    fun removal(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
    ): Removal? {
        val entry = Entries.of(data, itemId, date)?.takeIf { it.isPlanned } ?: return null
        return if (entry.schedule != null) {
            Removal.Skip(entry.occurrence.copy(status = OccurrenceStatus.SKIPPED, completedAt = null))
        } else {
            Removal.Tombstone(entry.occurrence)
        }
    }

    /** Fresh unticked copies of [from]'s planned lines for [to] (time frame kept, no logged time); a habit lands once per day (D9). */
    fun copies(
        data: PlanningData,
        from: LocalDate,
        to: LocalDate,
        only: String? = null,
    ): List<Occurrence> {
        val onTarget = Entries.on(data, to).filter { it.isPlanned }.mapTo(LinkedHashSet()) { it.item.id }
        // Copy day and week leave a day alone that the item was deleted from; "Copy to…" of one item puts it back
        if (only == null) onTarget += data.removedOn(to).keys
        return Entries
            .on(data, from)
            .filter { it.isPlanned && !it.item.archived && it.item.id !in onTarget && (only == null || it.item.id == only) }
            .sortedWith(compareBy({ it.sortKey }, { it.item.id }))
            .map { Lines.copyTo(it.occurrence, to) }
    }

    /** Copy week: each weekday of [fromWeek] onto the same weekday of [toWeek] (Monday-Sunday weeks, D5). */
    fun weekCopies(
        data: PlanningData,
        fromWeek: LocalDate,
        toWeek: LocalDate,
    ): List<Occurrence> {
        val from = fromWeek.isoWeekStart()
        val to = toWeek.isoWeekStart()
        return (0 until Recurrences.DAYS_PER_WEEK).flatMap { copies(data, from.plus(it, DateTimeUnit.DAY), to.plus(it, DateTimeUnit.DAY)) }
    }
}
