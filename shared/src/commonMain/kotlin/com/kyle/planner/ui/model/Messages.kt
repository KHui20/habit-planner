package com.kyle.planner.ui.model

import com.kyle.planner.domain.ProjectContents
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
            "go to the trash. Logged time stays in stats. There is no Restore button yet."
    }

    private fun count(
        n: Int,
        noun: String,
    ): String = "$n $noun" + if (n == 1) "" else "s"

    fun added(
        ok: Boolean,
        date: LocalDate,
    ): String = (if (ok) "Added to " else "Already on ") + Dates.shortDate(date)
}
