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
import com.kyle.planner.sync.Hlc
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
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
        if (!line.removed || line.deleted || expired(line.id, nowMs)) return null
        val mark = mark(line.id) ?: return null
        val offered =
            when (mark.from) {
                null -> true
                line.date -> stillCut(line, mark)
                // a day deleted with an earlier one comes back with that one, while that one is deleted
                else -> row(line.itemId, mark.from)?.removed != true
            }
        return mark.takeIf { offered }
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

    private fun expired(
        id: String,
        nowMs: Long,
    ): Boolean {
        val clock =
            db.fieldClockQueries
                .select(OccurrenceSpec.entity, id, REMOVED_FIELD)
                .executeAsOneOrNull()
                ?.hlc ?: return true
        val wall = runCatching { Hlc.decode(clock).wallMs }.getOrNull() ?: return true
        return nowMs - wall >= TRASH_DAYS.days.inWholeMilliseconds
    }

    /** Whether the series is still as "this and following" left it: a rule set since takes its place. */
    private fun stillCut(
        line: Occurrence,
        mark: RemovedMark,
    ): Boolean {
        val last = line.date.minus(1, DateTimeUnit.DAY)
        val untouched =
            mark.schedules.all { cut ->
                val row = db.scheduleQueries.selectById(cut.id).executeAsOneOrNull()
                row != null && row.deleted == cut.deleted && (cut.deleted || row.end_date == last.toString())
            }
        val ids = mark.schedules.mapTo(mutableSetOf()) { it.id }
        return untouched && !Series.repeatsOn(schedules(line.itemId).filter { it.id !in ids }, line.date)
    }
}
