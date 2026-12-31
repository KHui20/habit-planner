package com.kyle.planner.data

import com.kyle.planner.sync.DELETED_FIELD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** How many changes can be undone (D28). */
const val UNDO_LIMIT = 50

/** What Undo or Redo did. */
enum class ReplayResult {
    DONE,

    /** A row is no longer as the step left it (nothing was written). */
    REFUSED,

    /** There was nothing to undo or redo. */
    NOTHING,
}

internal data class RowKey(
    val spec: EntitySpec,
    val id: String,
)

/**
 * The delete that has a row in the trash: the [clock] of `deleted`, which orders the rows deleted together, and the
 * clock that dates it ([since], see [DELETED_SINCE_FIELD]). Undo and Redo delete with a new clock and keep [since].
 */
internal data class Trashed(
    val clock: String,
    val since: String,
)

/**
 * One row before and after one transaction, as the user sees it (null: not there, see [RowStates]).
 * [trashedBefore] and [trashedAfter] are the deletes while a project or item was in the trash; [restamp]
 * marks a row the transaction did not change but that was deleted after one it took out of the trash.
 */
internal class RowDiff(
    val key: RowKey,
    val before: Fields?,
    val after: Fields?,
    val trashedBefore: Trashed? = null,
    val trashedAfter: Trashed? = null,
    val restamp: Boolean = false,
    /** There was a row already, one that could not be seen. */
    val reused: Boolean = false,
)

/** What the history keeps of a [RowDiff]: only what Undo and Redo need, so that a large import stays small. */
internal sealed interface RowStep {
    val trashedBefore: Trashed? get() = null

    /**
     * A row that was not there: only a [stamp] of its values, and those a removal overwrites ([hidden]). A [reused]
     * row (a removed line added again) was there before, so older steps write it too: [hidden] is all of its values.
     */
    data class Created(
        val stamp: Int,
        val hidden: Fields,
        val reused: Boolean,
    ) : RowStep

    data class Removed(
        val before: Fields,
    ) : RowStep

    /** The changed columns only. */
    data class Changed(
        val before: Fields,
        val after: Fields,
        override val trashedBefore: Trashed?,
        val trashedAfter: Trashed?,
    ) : RowStep

    /** Stays in the trash; Undo deletes it again, so that it keeps its place among the rows deleted with it. */
    data class Restamp(
        override val trashedBefore: Trashed?,
    ) : RowStep
}

internal typealias Step = Map<RowKey, RowStep>

/** A mark of a row (see [REMOVED_FIELD]): no column, so no [RowStep] holds it. */
internal data class MarkKey(
    val row: RowKey,
    val field: String,
)

/** A mark before and after a step: Undo and Redo put it back with the rows. */
internal data class MarkStep(
    val before: JsonElement,
    val after: JsonElement,
)

internal typealias Marks = Map<MarkKey, MarkStep>

internal fun stampOf(
    spec: EntitySpec,
    fields: Fields,
): Int = spec.columns.map { fields[it] }.hashCode()

/** [step] with [diff], a later transaction on one of its rows or another, added. */
private fun MutableMap<RowKey, RowStep>.add(diff: RowDiff) {
    val earlier = this[diff.key]
    // the values before the first of the transactions
    val before =
        when (earlier) {
            null, is RowStep.Restamp -> diff.before
            is RowStep.Created -> null
            is RowStep.Removed -> earlier.before
            is RowStep.Changed -> diff.before?.plus(earlier.before)
        }
    val trashedBefore = if (earlier == null) diff.trashedBefore else earlier.trashedBefore
    val reused = (earlier as? RowStep.Created)?.reused ?: diff.reused
    val next = compact(RowDiff(diff.key, before, diff.after, trashedBefore, diff.trashedAfter, reused = reused))
    val restamp = if (diff.restamp || earlier is RowStep.Restamp) RowStep.Restamp(trashedBefore) else null
    val kept = next ?: restamp
    if (kept == null) remove(diff.key) else put(diff.key, kept)
}

private fun compact(diff: RowDiff): RowStep? {
    val before = diff.before
    val after = diff.after
    return when {
        before == null ->
            after?.let {
                val hidden = if (diff.reused) it else it.filterKeys(::overwrittenByRemoval)
                RowStep.Created(stampOf(diff.key.spec, it), hidden, diff.reused)
            }
        after == null -> RowStep.Removed(before)
        else -> {
            val changed = after.filter { (column, value) -> before[column] != value }.keys
            if (changed.isEmpty()) {
                null
            } else {
                RowStep.Changed(before.only(changed), after.only(changed), diff.trashedBefore, diff.trashedAfter)
            }
        }
    }
}

private fun Fields.only(columns: Set<Column>): Fields = columns.associateWith { getValue(it) }

private fun overwrittenByRemoval(column: Column): Boolean = column.field == DELETED_FIELD || column.field == EXTERNAL_ID

internal const val EXTERNAL_ID = "externalId"

internal val TRUE: JsonElement = JsonPrimitive(true)

internal val FALSE: JsonElement = JsonPrimitive(false)

/** One entry of the history; transactions recorded with the same [group] join into one. */
internal class HistoryEntry(
    val step: Step,
    val group: Any?,
    val marks: Marks = emptyMap(),
)

internal data class Stacks(
    val undo: List<HistoryEntry> = emptyList(),
    val redo: List<HistoryEntry> = emptyList(),
    val replays: Int = 0,
)

/**
 * The undo and redo stacks of this session: in memory only, gone with the process. Filled by [Writer.write] and
 * emptied by [Writer.undo] and [Writer.redo]; nothing else is a user change.
 */
class UndoHistory {
    private val stacks = MutableStateFlow(Stacks())

    internal val state: StateFlow<Stacks> = stacks.asStateFlow()

    val canUndo: Boolean get() = stacks.value.undo.isNotEmpty()

    val canRedo: Boolean get() = stacks.value.redo.isNotEmpty()

    /** How many steps Undo can take back. */
    val depth: Int get() = stacks.value.undo.size

    fun clear() = stacks.update { Stacks(replays = it.replays) }

    /** A new change: it joins the latest step if that is of the same [group], and clears redo. */
    internal fun record(
        diffs: List<RowDiff>,
        group: Any?,
        marked: Marks = emptyMap(),
    ) {
        if (diffs.isEmpty() && marked.isEmpty()) return
        stacks.update { s ->
            val joined = s.undo.lastOrNull()?.takeIf { group != null && it.group == group }
            val step = LinkedHashMap(joined?.step.orEmpty())
            diffs.forEach { step.add(it) }
            val marks = LinkedHashMap(joined?.marks.orEmpty())
            marked.forEach { (key, mark) -> marks[key] = MarkStep(marks[key]?.before ?: mark.before, mark.after) }
            val below = if (joined == null) s.undo else s.undo.dropLast(1)
            val undo = if (step.isEmpty() && marks.isEmpty()) below else (below + HistoryEntry(step, group, marks)).takeLast(UNDO_LIMIT)
            s.copy(undo = undo, redo = emptyList())
        }
    }

    internal fun next(undo: Boolean): HistoryEntry? = stacks.value.let { if (undo) it.undo else it.redo }.lastOrNull()

    /**
     * [entry] was undone (or redone): it goes to the other stack. A refused one takes its whole stack with it, as
     * the steps under it were made on top of it. Either way no later change joins an earlier step.
     */
    internal fun replayed(
        entry: HistoryEntry,
        undo: Boolean,
        done: Boolean,
    ) = stacks.update { s ->
        val from = (if (undo) s.undo else s.redo)
        val rest = if (done) from.filter { it !== entry }.map { HistoryEntry(it.step, null, it.marks) } else emptyList()
        val other = (if (undo) s.redo else s.undo).map { HistoryEntry(it.step, null, it.marks) }
        val to = if (done) other + HistoryEntry(entry.step, null, entry.marks) else other
        Stacks(if (undo) rest else to, if (undo) to else rest, s.replays + if (done) 1 else 0)
    }
}
