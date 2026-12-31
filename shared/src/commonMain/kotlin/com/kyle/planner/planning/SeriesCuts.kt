package com.kyle.planner.planning

import com.kyle.planner.data.CutSchedule
import com.kyle.planner.data.FOLLOWING_PREFIX
import com.kyle.planner.data.FollowingDelete
import com.kyle.planner.data.ItemSpec
import com.kyle.planner.data.Planner
import com.kyle.planner.data.Tx
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.SeriesValues
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull

/**
 * The repeats that "this and following" stopped (D69). Each delete has a record of the schedules it ended, so that
 * Restore gives back exactly those, whatever other deletes have done to the series since, and also when the item has
 * been added to the chosen day again (D72).
 */
internal class SeriesCuts(
    private val planner: Planner,
) {
    private val removed = RemovedLines(planner.db)

    /** The latest "this and following" chosen on [date] that is not reversed. */
    fun latest(
        itemId: String,
        date: LocalDate,
    ): FollowingDelete? = records(itemId).filter { it.from == date }.maxByOrNull { it.since }

    /** The latest "this and following" from [date] that Restore can still bring something back of. */
    fun standing(
        itemId: String,
        date: LocalDate,
        nowMs: Long,
    ): FollowingDelete? {
        val records = records(itemId).filter { it.from == date && !removed.expired(it.since, nowMs) && canResume(itemId, it) }
        val took = { removed.rows(itemId).any { it.removed && removed.mark(it.id)?.from == date } }
        return records.filter { it.schedules.isNotEmpty() || took() }.maxByOrNull { it.since }
    }

    /**
     * The days on `from`..`to` that do not have a deleted line to restore, the item being on them again (or nothing of
     * it), where Restore of a "this and following" is still to be offered: what is there, or an empty line.
     */
    fun stopped(
        itemId: String,
        from: LocalDate,
        to: LocalDate,
        nowMs: Long,
    ): List<Occurrence> {
        val days =
            records(itemId)
                .map { it.from }
                .distinct()
                .filter { it in from..to }
        if (days.isEmpty()) return emptyList()
        val rows = removed.rows(itemId).associateBy { it.date }
        return days
            .filter { rows[it]?.let { line -> removed.restorable(line, nowMs) } == null && standing(itemId, it, nowMs) != null }
            .map { rows[it]?.copy(movedTo = null, status = OccurrenceStatus.OPEN) ?: Occurrence(itemId, it) }
    }

    /**
     * What a day that no period covers was called and so on: what the period had that the latest standing delete took
     * it from, else the period it was last in.
     */
    fun valuesAt(
        itemId: String,
        date: LocalDate,
    ): SeriesValues =
        records(itemId)
            .sortedByDescending { it.since }
            .firstNotNullOfOrNull { record ->
                record.schedules.firstNotNullOfOrNull { cut ->
                    removed.schedule(cut.id)?.takeIf {
                        val end = if (cut.deleted) it.endDate else cut.end
                        date >= maxOf(record.from, it.startDate) && (end == null || date <= end)
                    }
                }
            }?.values
            ?.withoutTime ?: removed.valuesAt(itemId, date)

    /**
     * Whether Restore brings the repeat back: not after "Once", and not while a repeat set since covers any of the days
     * the delete took it from.
     */
    fun canResume(
        itemId: String,
        record: FollowingDelete,
    ): Boolean {
        val taken =
            record.schedules.mapNotNull { cut ->
                removed.schedule(cut.id)?.let { maxOf(record.from, it.startDate) to (if (cut.deleted) it.endDate else cut.end) }
            }
        val repeats = removed.schedules(itemId)
        return !record.ended &&
            taken.ifEmpty { listOf(record.from to null) }.none { (start, end) ->
                repeats.any { other -> (end == null || other.startDate <= end) && other.endDate.let { it == null || it >= start } }
            }
    }

    /** Restore of the delete itself: the repeat gets its days back, and its record goes. */
    fun reverse(
        write: Tx,
        itemId: String,
        record: FollowingDelete,
    ) {
        record.schedules.forEach { resume(write, it, record.from) }
        write.items.mark(itemId, FOLLOWING_PREFIX + record.id, JsonNull)
    }

    /** "Once" or a new repeat: the deletes [over] picks by their day no longer bring the old one back. */
    fun end(
        write: Tx,
        itemId: String,
        over: (LocalDate) -> Boolean,
    ) = records(itemId).filter { !it.ended && over(it.from) }.forEach {
        write.items.mark(itemId, FOLLOWING_PREFIX + it.id, it.copy(ended = true).encode())
    }

    /**
     * Gives back the days of [cut] from [from] on. A schedule still as the delete left it gets its end again; one
     * that another delete has ended earlier since stays so, and a schedule of their own brings these days back.
     */
    private fun resume(
        write: Tx,
        cut: CutSchedule,
        from: LocalDate,
    ) {
        val row = removed.schedule(cut.id) ?: return
        val end = if (cut.deleted) row.endDate else cut.end
        val asLeft = row.deleted == cut.deleted && (cut.deleted || row.endDate == from.minus(1, DateTimeUnit.DAY))
        if (asLeft) {
            write.schedules.update(cut.id) { it.copy(endDate = end, deleted = false) }
        } else {
            val own = row.copy(id = planner.ids.newId(), startDate = maxOf(from, row.startDate), endDate = end, deleted = false)
            write.schedules.create(own)
        }
    }

    private fun records(itemId: String): List<FollowingDelete> =
        planner.db.fieldClockQueries
            .selectForEntity(ItemSpec.entity, itemId)
            .executeAsList()
            .filter { it.field_.startsWith(FOLLOWING_PREFIX) }
            .mapNotNull { FollowingDelete.decodeOrNull(it.field_, Json.parseToJsonElement(it.value_json)) }
}
