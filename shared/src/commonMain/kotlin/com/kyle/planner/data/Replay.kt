package com.kyle.planner.data

import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.sync.DELETED_FIELD
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Undoes or redoes one [Step] inside one transaction, writing ordinary changes. Every row of the step is checked
 * first: if one is not as the step left it (something outside the history changed it, such as the trash purge or a
 * sync), nothing at all is written.
 */
internal class Replay(
    private val db: PlannerDatabase,
    private val rows: RowStates,
    private val scope: Writer.WriteScope,
    private val undo: Boolean,
) {
    /** A row to bring to [target] (null: not there); [trashed] orders the rows that go into the trash. */
    private class Write(
        val key: RowKey,
        val target: Fields?,
        val trashed: Trashed? = null,
    )

    // read once, before anything is written: a step can hold thousands of rows
    private val liveItems by lazy { db.itemQueries.selectLive().executeAsList() }
    private val byParent by lazy { liveItems.groupBy { it.parent_id } }
    private val byProject by lazy { liveItems.groupBy { it.project_id } }
    private val timedItems by lazy {
        db.timeEntryQueries
            .selectLive()
            .executeAsList()
            .mapNotNull { entry -> entry.occurrence_id?.let { OccurrenceId.parseOrNull(it) }?.let { it.first to entry.id } }
            .groupBy({ it.first }, { it.second })
    }

    fun run(
        step: Step,
        marks: Marks,
    ): ReplayResult {
        val writes = step.flatMap { (key, row) -> plan(key, row, step) ?: return ReplayResult.REFUSED }
        // Deleted together is read from the order of the clocks (see TrashIndex): keep the original order.
        val (toTrash, others) = writes.partition { it.trashed != null && it.target?.deleted() == true }
        others.forEach(::apply)
        toTrash.sortedBy { it.trashed?.clock }.forEach(::apply)
        marks.forEach { (key, mark) -> scope.mark(key.row.spec, key.row.id, key.field, if (undo) mark.before else mark.after) }
        return ReplayResult.DONE
    }

    /** What to write for one row of [step] (possibly nothing), or null to refuse the whole step. */
    private fun plan(
        key: RowKey,
        row: RowStep,
        step: Step,
    ): List<Write>? {
        val now = rows.visible(key)
        val writes =
            when (row) {
                is RowStep.Created -> created(key, row, now)
                is RowStep.Removed -> removed(key, row, now)
                is RowStep.Changed -> changed(key, row, now)
                is RowStep.Restamp -> restamp(key, row, now)
            }
        val strands =
            writes.orEmpty().any {
                val leaves = it.target == null || (now?.deleted() == false && it.target.deleted())
                leaves && orphans(key, gone = it.target == null, step)
            }
        return writes.takeUnless { strands }
    }

    private fun created(
        key: RowKey,
        row: RowStep.Created,
        now: Fields?,
    ): List<Write>? =
        if (undo) {
            now?.takeIf { stampOf(key.spec, it) == row.stamp }?.let { listOf(Write(key, null)) }
        } else {
            // brought back from what the undo left of it
            val back = rows.raw(key)?.plus(row.hidden)
            back?.takeIf { now == null && stampOf(key.spec, it) == row.stamp }?.let { listOf(Write(key, it)) }
        }

    private fun removed(
        key: RowKey,
        row: RowStep.Removed,
        now: Fields?,
    ): List<Write>? =
        if (undo) {
            if (now == null) listOf(Write(key, row.before)) else null
        } else {
            if (now == row.before) listOf(Write(key, null)) else null
        }

    private fun changed(
        key: RowKey,
        row: RowStep.Changed,
        now: Fields?,
    ): List<Write>? {
        val expected = if (undo) row.after else row.before
        if (now == null || expected.any { (column, value) -> now[column] != value }) return null
        val trashed = if (undo) row.trashedBefore else row.trashedAfter
        return listOf(Write(key, now + if (undo) row.before else row.after, trashed))
    }

    private fun restamp(
        key: RowKey,
        row: RowStep.Restamp,
        now: Fields?,
    ): List<Write>? =
        when {
            !undo -> emptyList()
            now?.deleted() != true -> null
            else -> listOf(Write(key, now, row.trashedBefore))
        }

    /**
     * Whether taking the project or item [key] away would strand something that is live and not part of [step]; with
     * [gone] its lines, rules and time entries count too (the trash keeps them, a removal would not).
     */
    private fun orphans(
        key: RowKey,
        gone: Boolean,
        step: Step,
    ): Boolean {
        if (key.spec != ItemSpec && key.spec != ProjectSpec) return false
        val project = key.spec == ProjectSpec
        val children = (if (project) byProject else byParent)[key.id].orEmpty().map { RowKey(ItemSpec, it.id) }
        val own = if (gone && !project) ownRows(key.id) else emptyList()
        return (children + own).any { it !in step }
    }

    private fun ownRows(itemId: String): List<RowKey> =
        db.occurrenceQueries
            .selectForItem(itemId)
            .executeAsList()
            .map { RowKey(OccurrenceSpec, it.id) } +
            db.scheduleQueries
                .selectForItem(itemId)
                .executeAsList()
                .map { RowKey(ScheduleSpec, it.id) } +
            timedItems[itemId].orEmpty().map { RowKey(TimeEntrySpec, it) }

    private fun apply(write: Write) {
        val (spec, id) = write.key
        val target = write.target
        if (target == null) {
            remove(write.key)
            return
        }
        val raw = rows.raw(write.key)
        val marked = (spec == ItemSpec || spec == ProjectSpec) && rows.isUndone(write.key)
        if (marked) scope.mark(spec, id, UNDONE_FIELD, FALSE)
        // a day is set again by writing it, even with the value the row already holds
        val changes = target.filter { (column, value) -> spec == DaySpec || raw?.get(column) != value }
        // deleting again writes `deleted` although it has not changed: its clock is what counts
        val again = write.trashed?.let { target.filterKeys { it.field == DELETED_FIELD } }.orEmpty()
        scope.put(spec, id, changes + again)
        // the trash goes on counting from the delete the user made (D66)
        write.trashed?.let { scope.mark(spec, id, DELETED_SINCE_FIELD, JsonPrimitive(it.since)) }
    }

    private fun remove(key: RowKey) {
        val (spec, id) = key
        if (spec == DaySpec) {
            scope.mark(spec, id, UNDONE_FIELD, TRUE)
            return
        }
        val deleted = requireNotNull(spec.column(DELETED_FIELD))
        val externalId = spec.column(EXTERNAL_ID)
        val freed =
            if (externalId != null && rows.raw(key)?.get(externalId) != JsonNull) {
                // free for the next import
                mapOf(externalId to JsonNull)
            } else {
                emptyMap()
            }
        scope.put(spec, id, mapOf(deleted to TRUE) + freed)
        if (spec == ItemSpec || spec == ProjectSpec) scope.mark(spec, id, UNDONE_FIELD, TRUE)
    }
}
