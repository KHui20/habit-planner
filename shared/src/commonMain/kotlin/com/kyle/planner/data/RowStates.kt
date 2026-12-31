package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import com.kyle.planner.db.Field_clock
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Settings
import com.kyle.planner.sync.DELETED_FIELD
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * The mark Undo leaves on a row whose creation it took back: a `field_clock` entry (and change-log row) of this field,
 * which is no column of any table. A project or item so marked is deleted but is not in the trash; a day setting has
 * no `deleted` column, and the mark stands until the day is set again.
 */
internal const val UNDONE_FIELD = "undone"

/**
 * The mark Undo and Redo leave on a project or item they delete again (D66): the clock of the delete the user made,
 * as a `field_clock` entry (and change-log row) of this field, which is no column of any table. It dates the row for
 * the trash and the purge while it is later than `deleted`; a delete made afterwards is later than it, and starts a
 * new date. No clock of `deleted` is rewritten, so merging stays "the higher clock wins".
 */
internal const val DELETED_SINCE_FIELD = "deletedSince"

/**
 * When each project and item in the trash was deleted, keyed (entity, id): the clock of the delete by the user. Which
 * rows were deleted together is another matter, read from the clocks of `deleted` themselves (see [TrashIndex]).
 */
internal fun PlannerDatabase.deletedSince(): Map<Pair<String, String>, String> {
    val again = fieldClockQueries.selectByField(DELETED_SINCE_FIELD).executeAsList().associateBy { it.entity to it.entity_id }
    return fieldClockQueries
        .selectByField(DELETED_FIELD)
        .executeAsList()
        .filter { it.value_json == "true" }
        .associate { row ->
            val key = row.entity to row.entity_id
            key to sinceOf(row.hlc, again[key])
        }
}

private fun sinceOf(
    deletedClock: String,
    again: Field_clock?,
): String {
    val mark = again?.takeIf { it.hlc > deletedClock } ?: return deletedClock
    return Json.parseToJsonElement(mark.value_json).jsonPrimitive.content
}

/** The projects and items whose creation was undone: to the trash and the import they are not there. */
internal fun PlannerDatabase.undone(): Stubs {
    val marks = fieldClockQueries.selectByField(UNDONE_FIELD).executeAsList().filter { it.value_json == "true" }

    fun ids(entity: String) = marks.filter { it.entity == entity }.mapTo(mutableSetOf()) { it.entity_id }
    return Stubs(ids(ItemSpec.entity), ids(ProjectSpec.entity))
}

/** Purge stubs and undone rows. */
internal fun PlannerDatabase.gone(): Stubs {
    val stubs = stubs()
    val undone = undone()
    return Stubs(stubs.items + undone.items, stubs.projects + undone.projects)
}

/** The days (ISO dates) whose setting was undone and not set since: they follow the default again. */
internal fun PlannerDatabase.unsetDays(): Set<String> =
    fieldClockQueries
        .selectByEntityField(DaySpec.entity, UNDONE_FIELD)
        .executeAsList()
        .filter { it.value_json == "true" }
        .filter { mark ->
            val set = fieldClockQueries.select(DaySpec.entity, mark.entity_id, DaySpec.cascadeTimes.field).executeAsOneOrNull()
            set == null || set.hlc < mark.hlc
        }.mapTo(mutableSetOf()) { it.entity_id }

/** Rows as the user sees them: null when there is none, or what there is of it cannot be seen. */
internal class RowStates(
    private val db: PlannerDatabase,
    private val driver: SqlDriver,
) {
    /** The table row, hidden or not. */
    fun raw(key: RowKey): Fields? {
        val columns = key.spec.columns
        val sql = "SELECT ${columns.joinToString { it.name }} FROM ${key.spec.table} WHERE id = ?"
        return driver
            .executeQuery(null, sql, { cursor ->
                val row = if (cursor.next().value) columns.indices.associate { columns[it] to cursor.value(it, columns[it]) } else null
                QueryResult.Value(row)
            }, 1) { bindString(0, key.id) }
            .value
    }

    fun visible(key: RowKey): Fields? {
        val row = raw(key)
        return when (key.spec) {
            // a missing settings row reads as the defaults
            SettingsSpec -> row ?: Settings().toFields()
            DaySpec -> row?.takeUnless { key.id in db.unsetDays() }
            ItemSpec, ProjectSpec -> row?.takeUnless { it.deleted() && isUndone(key) }
            // a deleted line, rule or time entry is not shown anywhere
            else -> row?.takeUnless { it.deleted() }
        }
    }

    fun isUndone(key: RowKey): Boolean =
        db.fieldClockQueries
            .select(key.spec.entity, key.id, UNDONE_FIELD)
            .executeAsOneOrNull()
            ?.value_json == "true"

    /** The delete of the project or item, while it is in the trash. */
    fun trashed(
        key: RowKey,
        state: Fields?,
    ): Trashed? {
        if ((key.spec != ItemSpec && key.spec != ProjectSpec) || state?.deleted() != true) return null
        val clock = clockOf(key, DELETED_FIELD)?.hlc ?: return null
        return Trashed(clock, sinceOf(clock, clockOf(key, DELETED_SINCE_FIELD)))
    }

    private fun clockOf(
        key: RowKey,
        field: String,
    ): Field_clock? = db.fieldClockQueries.select(key.spec.entity, key.id, field).executeAsOneOrNull()

    private fun SqlCursor.value(
        index: Int,
        column: Column,
    ): JsonElement =
        when (column.type) {
            ColumnType.TEXT -> getString(index)?.let { JsonPrimitive(it) }
            ColumnType.INTEGER -> getLong(index)?.let { JsonPrimitive(it) }
            ColumnType.BOOLEAN -> getLong(index)?.let { JsonPrimitive(it != 0L) }
            ColumnType.JSON -> getString(index)?.let { Json.parseToJsonElement(it) }
        } ?: JsonNull
}

internal fun Fields.deleted(): Boolean = entries.any { it.key.field == DELETED_FIELD && it.value == TRUE }

/** Notes the rows one transaction writes: how they were before its first write and how they are at its end. */
internal class Recorder(
    private val db: PlannerDatabase,
    private val rows: RowStates,
) {
    private class Before(
        val state: Fields?,
        val trashed: Trashed?,
        val reused: Boolean,
    )

    private val touched = LinkedHashMap<RowKey, Before>()
    private val marked = LinkedHashMap<MarkKey, JsonElement>()

    fun touch(key: RowKey) {
        if (key in touched) return
        val state = rows.visible(key)
        touched[key] = Before(state, rows.trashed(key, state), state == null && rows.raw(key) != null)
    }

    fun touchMark(key: MarkKey) {
        if (key !in marked) marked[key] = mark(key)
    }

    fun marks(): Marks =
        marked
            .mapValues { (key, before) -> MarkStep(before, mark(key)) }
            .filterValues { it.before != it.after }

    /** The mark as it stands, a `removed` one carrying its date: putting it back must not restart the 30 days. */
    private fun mark(key: MarkKey): JsonElement {
        val stored = db.fieldClockQueries.select(key.row.spec.entity, key.row.id, key.field).executeAsOneOrNull()
        val value = stored?.let { Json.parseToJsonElement(it.value_json) } ?: return JsonNull
        return if (key.field == REMOVED_FIELD) RemovedMark.dated(value, stored.hlc) else value
    }

    fun diffs(): List<RowDiff> {
        val changed =
            touched.mapNotNull { (key, before) ->
                val after = rows.visible(key)
                if (after == before.state) {
                    null
                } else {
                    RowDiff(key, before.state, after, before.trashed, rows.trashed(key, after), reused = before.reused)
                }
            }
        return changed + leftInTrash(changed)
    }

    /**
     * The rows still in the trash under one that [changed] took out of it, deleted after it (an import restores only
     * what its file names). Which rows were deleted together is read from the order of their clocks (see [TrashIndex]),
     * so Undo has to delete these again after the one above them.
     */
    private fun leftInTrash(changed: List<RowDiff>): List<RowDiff> {
        val restored = changed.filter { it.trashedBefore != null && it.after?.deleted() == false }
        if (restored.isEmpty()) return emptyList()
        val items = db.itemQueries.selectAll().executeAsList()
        val children = items.groupBy { it.parent_id }
        val inProject = items.groupBy { it.project_id }
        val written = changed.mapTo(mutableSetOf()) { it.key }
        val found = LinkedHashMap<RowKey, RowDiff>()
        restored.forEach { root ->
            val from = root.trashedBefore?.clock.orEmpty()
            val top = if (root.key.spec == ProjectSpec) inProject[root.key.id] else children[root.key.id]
            val queue = ArrayDeque(top.orEmpty())
            val seen = mutableSetOf<String>()
            while (queue.isNotEmpty()) {
                val row = queue.removeFirst()
                if (!seen.add(row.id)) continue
                queue += children[row.id].orEmpty()
                val key = RowKey(ItemSpec, row.id)
                val state = if (row.deleted && key !in written) rows.visible(key) else null
                val trashed = rows.trashed(key, state)
                if (trashed != null && trashed.clock > from) {
                    found[key] = RowDiff(key, state, state, trashed, trashed, restamp = true)
                }
            }
        }
        return found.values.toList()
    }
}
