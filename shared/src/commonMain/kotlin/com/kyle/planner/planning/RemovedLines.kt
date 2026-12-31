package com.kyle.planner.planning

import com.kyle.planner.data.OccurrenceSpec
import com.kyle.planner.data.REMOVED_FIELD
import com.kyle.planner.data.RemovedMark
import com.kyle.planner.data.TRASH_DAYS
import com.kyle.planner.data.toDomain
import com.kyle.planner.data.toDomainOrNull
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.SeriesValues
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.days

/** Reads the removed lines (D69): what was taken with each, and which "Show deleted" may still bring back. */
internal class RemovedLines(
    private val db: PlannerDatabase,
) {
    /** The stored lines of the item, removed ones included. */
    fun rows(itemId: String): List<Occurrence> =
        db.occurrenceQueries
            .selectForItem(itemId)
            .executeAsList()
            .map { it.toDomain() }

    fun schedules(itemId: String): List<Schedule> =
        db.scheduleQueries
            .selectForItem(itemId)
            .executeAsList()
            .mapNotNull { it.toDomainOrNull() }

    /** The mark of the line, with the date of its delete. */
    fun mark(id: String): RemovedMark? =
        db.fieldClockQueries
            .select(OccurrenceSpec.entity, id, REMOVED_FIELD)
            .executeAsOneOrNull()
            ?.let { RemovedMark.decodeOrNull(RemovedMark.dated(Json.parseToJsonElement(it.value_json), it.hlc)) }

    /** The lines of live items on `from`..`to` that "Show deleted" offers Restore for at [nowMs]. */
    fun restorable(
        from: LocalDate,
        to: LocalDate,
        nowMs: Long,
    ): List<Occurrence> =
        db.occurrenceQueries
            .selectBetween(from.toString(), to.toString())
            .executeAsList()
            .map { it.toDomain() }
            .filter { restorable(it, nowMs) != null }

    /** What Restore of [line] would bring back, or null if it is not offered. */
    fun restorable(
        line: Occurrence,
        nowMs: Long,
    ): RemovedMark? {
        val mark = mark(line.id).takeIf { line.removed && !line.deleted } ?: return null
        val kept = mark.since?.let { nowMs - it < TRASH_DAYS.days.inWholeMilliseconds } == true
        // a day deleted with an earlier one comes back with that one, while that one is deleted
        val offered = mark.from == null || mark.from == line.date || row(line.itemId, mark.from)?.removed != true
        return mark.takeIf { kept && offered }
    }

    private fun row(
        itemId: String,
        date: LocalDate,
    ): Occurrence? =
        db.occurrenceQueries
            .selectById(OccurrenceId.of(itemId, date))
            .executeAsOneOrNull()
            ?.toDomain()
            ?.takeUnless { it.deleted }

    /** The values a day had when it was deleted on its own, from the period it was in then, ended or not. */
    fun valuesAt(
        itemId: String,
        date: LocalDate,
    ): SeriesValues =
        db.scheduleQueries
            .selectIdsOfItem(itemId)
            .executeAsList()
            .mapNotNull { schedule(it) }
            .filter { it.startDate <= date }
            .maxWithOrNull(compareBy({ it.startDate }, { !it.deleted }))
            ?.values
            ?.withoutTime ?: SeriesValues.NONE

    /** The schedule, deleted or not. */
    fun schedule(id: String): Schedule? =
        db.scheduleQueries
            .selectById(id)
            .executeAsOneOrNull()
            ?.toDomainOrNull()
}
