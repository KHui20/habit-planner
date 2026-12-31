package com.kyle.planner.ui.model

import com.kyle.planner.data.TRASH_DAYS
import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.domain.Recurrence
import kotlinx.datetime.LocalDate

/** Texts of delete and Restore. */
object TrashMessages {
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

    const val NOTHING_THERE = "There is nothing on that day to delete"

    /** The line under the title of the delete dialog of a repeating item. */
    fun repeats(rule: Recurrence?): String =
        when {
            rule == Recurrence.Daily || (rule is Recurrence.EveryNDays && rule.n == 1) -> "Repeats daily"
            rule is Recurrence.EveryNDays -> "Repeats every ${rule.n} days"
            rule == null -> "Repeats"
            else -> "Repeats " + Format.repeat(rule)
        }

    fun onlyThisOne(date: LocalDate): String = "Only ${Dates.shortDate(date)}"

    fun onwards(date: LocalDate): String = "${Dates.shortDate(date)} onwards"

    /** "This and following" from [date]; [ticked] ticked days go with it. */
    fun thisAndFollowing(
        date: LocalDate,
        ticked: Int,
    ): String {
        val days =
            when (ticked) {
                0 -> ""
                1 -> ", including 1 ticked day"
                else -> ", including $ticked ticked days"
            }
        return onwards(date) + days
    }

    fun wholeSeries(subtasks: Int): String {
        val also =
            when (subtasks) {
                0 -> ""
                1 -> ", with its 1 subtask"
                else -> ", with its $subtasks subtasks"
            }
        return "The whole item goes to the trash$also"
    }

    fun restored(result: RestoreResult): String =
        when (result) {
            is RestoreResult.Restored -> {
                val others = result.rows - 1
                val what = if (result.ref.isProject) "project “${result.title}”" else "“${result.title}”"
                val noun = if (result.ref.isProject) "task" else "subtask"
                val with = if (others > 0) " with $others $noun" + if (others == 1) "" else "s" else ""
                "Restored $what$with"
            }
            is RestoreResult.Blocked -> restoreFirst(result.title)
            RestoreResult.Gone -> "Nothing to restore"
        }

    /** What a row says when something deleted later holds it. */
    fun restoreFirst(title: String): String = "Restore “$title” first"
}
