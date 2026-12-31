package com.kyle.planner.planning

import com.kyle.planner.data.OccurrenceSpec
import com.kyle.planner.data.REMOVED_FIELD
import com.kyle.planner.data.RemovedMark
import com.kyle.planner.data.ScheduleSpec
import com.kyle.planner.data.TRASH_DAYS
import com.kyle.planner.data.toDomain
import com.kyle.planner.data.toDomainOrNull
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.sync.DELETED_FIELD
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

    fun mark(id: String): RemovedMark? =
        db.fieldClockQueries
            .select(OccurrenceSpec.entity, id, REMOVED_FIELD)
            .executeAsOneOrNull()
            ?.let { RemovedMark.decodeOrNull(Json.parseToJsonElement(it.value_json)) }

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
        // a day deleted with an earlier one comes back with that one, while that one is deleted
        val offered = mark.from == null || mark.from == line.date || row(line.itemId, mark.from)?.removed != true
        return mark.takeIf { offered && !expired(it.since, nowMs) }
    }

    /** Whether the 30 days of a delete made at [since] are over. */
    fun expired(
        since: Long,
        nowMs: Long,
    ): Boolean = nowMs - since >= TRASH_DAYS.days.inWholeMilliseconds

    private fun row(
        itemId: String,
        date: LocalDate,
    ): Occurrence? =
        db.occurrenceQueries
            .selectById(OccurrenceId.of(itemId, date))
            .executeAsOneOrNull()
            ?.toDomain()
            ?.takeUnless { it.deleted }

    /**
     * The values of the period [date] was last in, ended or not: of those starting latest, a live one, else the one
     * deleted last (a period that Undo took back again is deleted too).
     */
    fun valuesAt(
        itemId: String,
        date: LocalDate,
    ): SeriesValues =
        db.scheduleQueries
            .selectIdsOfItem(itemId)
            .executeAsList()
            .mapNotNull { schedule(it) }
            .filter { it.startDate <= date }
            .maxWithOrNull(compareBy({ it.startDate }, { !it.deleted }, { deletedAt(it.id) }))
            ?.values
            ?.withoutTime ?: SeriesValues.NONE

    private fun deletedAt(scheduleId: String): String =
        db.fieldClockQueries
            .select(ScheduleSpec.entity, scheduleId, DELETED_FIELD)
            .executeAsOneOrNull()
            ?.hlc
            .orEmpty()

    /** The schedule, deleted or not. */
    fun schedule(id: String): Schedule? =
        db.scheduleQueries
            .selectById(id)
            .executeAsOneOrNull()
            ?.toDomainOrNull()
}
