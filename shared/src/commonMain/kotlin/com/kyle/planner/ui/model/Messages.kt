package com.kyle.planner.ui.model

import com.kyle.planner.data.TRASH_DAYS
import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.domain.ProjectContents
import com.kyle.planner.importing.ImportParseResult
import com.kyle.planner.importing.ImportSummary
import com.kyle.planner.planning.MoveResult
import kotlinx.datetime.LocalDate

/** Snackbar and label texts. */
object Messages {
    /** Stats streak section when nothing repeats yet. The two spaces after the dash are 0.1.0's. */
    const val NO_STREAKS = "—  Repeating items show their streaks here."

    /** "k of n done" (Today card); a dash when there is nothing to count. */
    fun doneOf(count: Pair<Int, Int>?): String {
        if (count == null || count.second <= 0) return Format.DASH
        return "${count.first} of ${count.second} done"
    }

    fun moved(
        result: MoveResult,
        to: LocalDate,
    ): String =
        when (result) {
            is MoveResult.Moved -> "Moved to ${Dates.shortDate(to)}"
            is MoveResult.Undone -> "Moved back to ${Dates.shortDate(to)}; the move is undone"
            MoveResult.AlreadyOnTarget -> "Already on ${Dates.shortDate(to)}"
            MoveResult.MovedAwayFromTarget -> "It was moved away from ${Dates.shortDate(to)}; undo that move there"
            MoveResult.NotOnSourceDay -> "Nothing to move"
        }

    /** The project delete confirmation: how much goes with the project. */
    fun deleteProject(contents: ProjectContents): String {
        val tasks = count(contents.tasks, "task")
        val habits = if (contents.habits > 0) " and " + count(contents.habits, "habit") else ""
        return "It has $tasks$habits (subtasks, scheduled and done ones included). The project and everything in it " +
            "go to the trash. You can restore them for $TRASH_DAYS days (Settings, Show deleted). Logged time stays in stats."
    }

    /** The item delete confirmation; [subtasks] go with it. */
    fun deleteItem(subtasks: Int): String {
        val also =
            when (subtasks) {
                0 -> ""
                1 -> "Its 1 subtask is deleted too. "
                else -> "Its $subtasks subtasks are deleted too. "
            }
        val what = if (subtasks == 0) "It goes" else "They go"
        return "$also$what to the trash. You can restore for $TRASH_DAYS days (Settings, Show deleted). " +
            "Logged time stays in stats."
    }

    fun restored(result: RestoreResult): String =
        when (result) {
            is RestoreResult.Restored -> {
                val others = result.rows - 1
                val what = if (result.ref.isProject) "project “${result.title}”" else "“${result.title}”"
                val noun = if (result.ref.isProject) "task" else "subtask"
                "Restored $what" + if (others > 0) " with ${count(others, noun)}" else ""
            }
            is RestoreResult.Blocked -> restoreFirst(result.title)
            RestoreResult.Gone -> "Nothing to restore"
        }

    /** What a row says when something deleted later holds it. */
    fun restoreFirst(title: String): String = "Restore “$title” first"

    /** The import preview, one paragraph each; only what applies. */
    fun importPreview(s: ImportSummary): List<String> =
        listOfNotNull(
            "Projects: ${s.projectsAdded} to add, ${s.projectsUpdated} to update",
            "Tasks and subtasks: ${s.tasksAdded} to add, ${s.tasksUpdated} to update",
            if (s.unchanged > 0) "${count(s.unchanged, "row")} already match the file" else null,
            done(s),
            restored(s),
            if (s.changesNothing) null else "Nothing is deleted.",
        )

    private fun done(s: ImportSummary): String? {
        if (s.markedDone + s.reopened == 0) return null
        return "The file wins on done: ${s.markedDone} will be marked done, ${s.reopened} reopened. " +
            "Days: ${s.dayTicks} to tick, ${s.dayUnticks} to untick. Planned times, schedules and logged time are not changed."
    }

    private fun restored(s: ImportSummary): String? {
        if (s.projectsRestored + s.tasksRestored == 0) return null
        return "In the trash here, will be restored and updated: " +
            count(s.projectsRestored, "project") + ", " + count(s.tasksRestored, "task") +
            ". Anything else deleted with them stays deleted."
    }

    fun importErrors(problems: ImportParseResult.Invalid): List<String> {
        val more = problems.total - problems.errors.size
        return problems.errors.map { "${it.path}: ${it.message}" } +
            listOfNotNull(if (more > 0) "…and ${count(more, "more error")}" else null)
    }

    fun imported(s: ImportSummary): String =
        "Imported: ${count(s.projectsAdded, "project")} and ${count(s.tasksAdded, "task")} added, " +
            "${s.projectsUpdated + s.tasksUpdated} updated" +
            (s.projectsRestored + s.tasksRestored).let { if (it > 0) ", $it restored" else "" }

    private fun count(
        n: Int,
        noun: String,
    ): String = "$n $noun" + if (n == 1) "" else "s"

    fun added(
        ok: Boolean,
        date: LocalDate,
    ): String = (if (ok) "Added to " else "Already on ") + Dates.shortDate(date)
}
