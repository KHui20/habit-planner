package com.kyle.planner.ui.model

import com.kyle.planner.data.TRASH_DAYS
import com.kyle.planner.data.repo.RestoreResult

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
