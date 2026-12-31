package com.kyle.planner.ui.model

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.TimeEntry
import com.kyle.planner.planning.DayLine
import com.kyle.planner.planning.SortKeys
import com.kyle.planner.planning.reopenCut
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** UI actions that span several services: add, copy, subtasks, projects and the repeat rule. */
object Commands {
    /** Creates the item (and its schedule if it repeats); a one-off item is put on [date] when the draft asks for it. */
    suspend fun quickAdd(
        env: AppEnv,
        draft: QuickAddDraft,
        date: LocalDate,
    ): Item {
        val p = env.planner
        val item = draft.item(p.ids.newId(), nextSortKey(p))
        val rule = draft.repeat.rule(date)
        p.writer.asOneStep {
            p.writer.write { write ->
                write.items.create(item)
                if (rule != null) write.schedules.create(Schedule(p.ids.newId(), item.id, rule, date))
            }
            if (rule == null && draft.placeOnDay) {
                env.planning.backlog.addToDay(item.id, date, draft.startTime, draft.duration)
            }
        }
        return item
    }

    /**
     * Copies [line] onto [date]. A habit copies its own line (a habit lands once per day); a task is copied as a new
     * task and the copy is placed with the line's time frame. True if a line was added.
     */
    suspend fun copyTo(
        env: AppEnv,
        line: DayLine,
        date: LocalDate,
    ): Boolean {
        val p = env.planner
        if (line.item.kind == ItemKind.HABIT) {
            return env.planning.copy.copyOccurrence(line.item.id, line.occurrence.date, date)
        }
        // a copy is a new task: it is not the imported row, and it starts not done
        val copy = line.item.copy(id = p.ids.newId(), sortKey = nextSortKey(p), externalId = null, doneOverride = null)
        return p.writer.asOneStep {
            p.items.create(copy)
            env.planning.backlog.addToDay(copy.id, date, line.start, line.minutes, line.startDayOffset) != null
        }
    }

    suspend fun logTime(
        env: AppEnv,
        itemId: String,
        date: LocalDate,
        minutes: Int,
    ): TimeEntry = env.planning.timeLog.logTime(itemId, date, minutes)

    suspend fun addSubtask(
        env: AppEnv,
        parent: Item,
        title: String,
    ): Item {
        require(title.isNotBlank()) { "Enter a title" }
        val p = env.planner
        val item = Item(p.ids.newId(), ItemKind.TASK, title.trim(), parentId = parent.id, sortKey = nextSortKey(p))
        p.items.create(item)
        return item
    }

    suspend fun createProject(
        env: AppEnv,
        name: String,
    ): Project {
        require(name.isNotBlank()) { "Enter a project name" }
        val p = env.planner
        val last =
            p.projects
                .observeAll()
                .first()
                .maxOfOrNull { it.sortKey }
        val project = Project(p.ids.newId(), name.trim(), sortKey = SortKeys.between(last, null) ?: "")
        p.projects.create(project)
        return project
    }

    /** Renames and recolours a project ([color] is ARGB, 0 = none) and, unless [notes] is null, sets its notes. */
    suspend fun editProject(
        env: AppEnv,
        id: String,
        name: String,
        color: Long,
        notes: String? = null,
    ): Project? {
        require(name.isNotBlank()) { "Enter a project name" }
        return env.planner.projects.update(id) {
            // an untouched empty field stays "no notes"
            val changed = notes != null && notes != it.notes.orEmpty()
            it.copy(name = name.trim(), color = color, notes = if (changed) notes else it.notes)
        }
    }

    /**
     * Moves a project to position [toIndex] of the Plan list. Only its `sort_key` changes; if no key fits between the
     * new neighbours (duplicate keys), every project gets a fresh one in the same write.
     */
    suspend fun moveProject(
        env: AppEnv,
        id: String,
        toIndex: Int,
    ) {
        val p = env.planner
        val shown =
            p.projects
                .observeAll()
                .first()
                .filter { !it.archived }
        val moving = shown.firstOrNull { it.id == id } ?: return
        val order = shown.filter { it.id != id }.toMutableList()
        val at = toIndex.coerceIn(0, order.size)
        val key = SortKeys.between(order.getOrNull(at - 1)?.sortKey, order.getOrNull(at)?.sortKey)
        order.add(at, moving)
        val keys =
            if (key != null) {
                mapOf(id to key)
            } else {
                order.map { it.id }.zip(SortKeys.spread(order.size)).toMap()
            }
        p.writer.write { write ->
            keys.forEach { (projectId, sortKey) -> write.projects.update(projectId) { it.copy(sortKey = sortKey) } }
        }
    }

    /**
     * Changes the repeat rule of [itemId] from [from] on: schedules that start on or after [from] are deleted, earlier
     * ones are ended the day before, and the new rule (if any) starts on [from].
     */
    suspend fun setRepeat(
        env: AppEnv,
        itemId: String,
        repeat: RepeatDraft,
        from: LocalDate,
    ) {
        repeat.problem()?.let { throw IllegalArgumentException(it) }
        val p = env.planner
        val current =
            p.schedules
                .observeForItem(itemId)
                .first()
                .filter { it.endDate == null || it.endDate >= from }
        val rule = repeat.rule(from)
        p.writer.write { write ->
            for (s in current) {
                if (s.startDate >= from) {
                    write.schedules.delete(s.id)
                } else {
                    write.schedules.update(s.id) { it.copy(endDate = from.minus(1, DateTimeUnit.DAY)) }
                }
            }
            if (rule != null) {
                write.schedules.create(Schedule(p.ids.newId(), itemId, rule, from))
                write.reopenCut(p, itemId, from)
            }
        }
    }

    /** A sort key after every existing item's, so a new item lands at the end of its lists. */
    suspend fun nextSortKey(p: Planner): String =
        SortKeys.between(
            p.items
                .observeAll()
                .first()
                .maxOfOrNull { it.sortKey },
            null,
        ) ?: ""
}
