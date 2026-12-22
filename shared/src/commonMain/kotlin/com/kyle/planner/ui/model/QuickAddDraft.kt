package com.kyle.planner.ui.model

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.DayLine
import com.kyle.planner.planning.DayPlan
import kotlinx.datetime.LocalTime

/** The quick-add sheet's state; text fields are kept as typed and parsed on read. */
data class QuickAddDraft(
    val title: String = "",
    val kind: ItemKind = ItemKind.TASK,
    val repeat: RepeatDraft = RepeatDraft(),
    val start: String = "",
    val minutes: String = "",
    val target: String = "",
    val projectId: String? = null,
    val parentId: String? = null,
    val priority: Int = 0,
    val placeOnDay: Boolean = true,
) {
    val startTime: LocalTime? get() = Input.parseTime(start)
    val duration: Int? get() = Input.parseMinutes(minutes)
    val targetMinutes: Int? get() = Input.parseMinutes(target)

    /** What is wrong with the input, or null when it can be added. */
    fun problem(): String? =
        when {
            title.isBlank() -> "Enter a title"
            start.isNotBlank() && startTime == null -> "Start time looks wrong; use 07:30"
            minutes.isNotBlank() && duration == null -> "Duration must be 1 to 1440 minutes"
            target.isNotBlank() && targetMinutes == null -> "Target must be 1 to 1440 minutes"
            else -> repeat.problem()
        }

    /** The item to create; a start and length are item defaults only for a repeating item. */
    fun item(
        id: String,
        sortKey: String,
    ): Item {
        val recurring = repeat.kind != RepeatKind.NONE
        return Item(
            id = id,
            kind = kind,
            title = title.trim(),
            projectId = projectId,
            parentId = parentId,
            priority = priority,
            defaultStartTime = if (recurring) startTime else null,
            defaultMinutes = if (recurring) duration else null,
            targetMinutes = targetMinutes,
            sortKey = sortKey,
        )
    }
}

/**
 * [lines] in display order with each line whose parent is also on the day listed right under that parent, with its
 * depth. Lines in a parent cycle are still listed (at depth 0), once.
 */
fun nestUnderParents(lines: List<DayLine>): List<Pair<DayLine, Int>> {
    val ids = lines.mapTo(LinkedHashSet()) { it.item.id }
    val childrenOf = lines.filter { it.item.parentId in ids }.groupBy { it.item.parentId }
    val out = mutableListOf<Pair<DayLine, Int>>()
    val seen = mutableSetOf<String>()

    fun visit(
        line: DayLine,
        depth: Int,
    ) {
        if (seen.add(line.item.id)) {
            out.add(line to depth)
            childrenOf[line.item.id].orEmpty().forEach { visit(it, depth + 1) }
        }
    }
    lines.filter { it.item.parentId !in ids }.forEach { visit(it, 0) }
    lines.forEach { visit(it, 0) }
    return out
}

/** (k, n) for the Today card: top-level lines that are not skipped or moved; sub-items count through their parent's k/n. */
fun doneCount(plan: DayPlan): Pair<Int, Int> {
    val counted =
        nestUnderParents(plan.lines)
            .filter { (line, depth) -> depth == 0 && line.status != OccurrenceStatus.SKIPPED && line.status != OccurrenceStatus.MOVED }
            .map { it.first }
    return counted.count { it.status == OccurrenceStatus.DONE } to counted.size
}
