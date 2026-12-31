package com.kyle.planner.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.ProjectContents
import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.DayLine
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Input
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** What a Today row needs: the services, the action runner, today's date, and how to open an item or a dialog. */
class DayHost(
    val env: AppEnv,
    val actions: UiActions,
    val today: LocalDate,
    val openItem: (String, LocalDate) -> Unit,
    val dialog: (TodayDialog) -> Unit,
)

/** The dialogs the Today screen can show; each carries what it acts on. */
sealed interface TodayDialog {
    data class MoveTo(
        val line: DayLine,
    ) : TodayDialog

    data class EditTime(
        val line: DayLine,
    ) : TodayDialog

    data class CopyTo(
        val line: DayLine,
    ) : TodayDialog

    data class LogTime(
        val line: DayLine,
    ) : TodayDialog

    /** "Delete…" on a repeating item's line of [date]: asks which days. */
    data class DeleteRepeating(
        val itemId: String,
        val title: String,
        val date: LocalDate,
    ) : TodayDialog

    /** A greyed moved or deleted line of the week: Undo move or Restore. */
    data class Hidden(
        val line: CalendarLine,
    ) : TodayDialog

    data object PickDay : TodayDialog

    data object CopyDay : TodayDialog

    data object CopyWeek : TodayDialog

    /** [date] when it is not the shown day; [fromPlan] offers "From Plan list" (the calendar). */
    data class QuickAdd(
        val draft: QuickAddDraft,
        val date: LocalDate? = null,
        val fromPlan: Boolean = false,
    ) : TodayDialog

    /** Pick a task of the Plan list for [date], at [start] for [minutes] when given. */
    data class FromPlan(
        val date: LocalDate,
        val start: LocalTime?,
        val minutes: Int?,
    ) : TodayDialog
}

/** What a Plan row needs. */
class PlanHost(
    val env: AppEnv,
    val actions: UiActions,
    val today: LocalDate,
    val open: (String) -> Unit,
    val act: (PlanAction) -> Unit,
)

/** What a Plan row asks the screen to do. */
sealed interface PlanAction {
    data class Toggle(
        val id: String,
    ) : PlanAction

    data class Subtask(
        val item: Item,
    ) : PlanAction

    data class ToDate(
        val item: Item,
    ) : PlanAction

    data class NewTask(
        val projectId: String?,
    ) : PlanAction

    /** The arrow of a project: hide or show its task list. */
    data class Fold(
        val projectId: String,
    ) : PlanAction

    data class EditProject(
        val project: Project,
    ) : PlanAction

    data class DeleteProject(
        val project: Project,
    ) : PlanAction
}

internal sealed interface PlanDialog {
    data object NewProject : PlanDialog

    data class NewTask(
        val projectId: String?,
    ) : PlanDialog

    data class AddSubtask(
        val parent: Item,
    ) : PlanDialog

    data class AddToDate(
        val item: Item,
    ) : PlanDialog

    data class EditProject(
        val project: Project,
    ) : PlanDialog

    data class DeleteProject(
        val project: Project,
        val contents: ProjectContents,
    ) : PlanDialog
}

/** The dialogs of the item detail page. */
sealed interface DetailDialog {
    data object Repeat : DetailDialog

    data object TimeFrame : DetailDialog

    data object Target : DetailDialog

    data object Due : DetailDialog

    data object AddToDate : DetailDialog

    data object AddSubtask : DetailDialog

    data object Reminder : DetailDialog

    data class Delete(
        val descendants: Int,
    ) : DetailDialog

    /** "Delete…" on a repeating item: asks which days. */
    data object DeleteRepeating : DetailDialog
}

/** The two free-text fields of the item detail page: [tag] is the test tag, [single] a one-line field. */
internal enum class ItemText(
    val label: String,
    val tag: String,
    val single: Boolean,
) {
    TITLE("Title", UiTags.TITLE_FIELD, true),
    NOTES("Notes", UiTags.NOTES_FIELD, false),
}

/** A one-field prompt: [validate] returns the problem text or null. */
data class PromptSpec(
    val title: String,
    val label: String,
    val initial: String = "",
    val number: Boolean = false,
    val validate: (String) -> String? = { if (it.isBlank()) "Required" else null },
) {
    companion object {
        fun subtask(parentTitle: String): PromptSpec = PromptSpec("Subtask of “$parentTitle”", "Title")

        /** A minutes prompt: 1 to 1440; an empty value is allowed when [optional]. */
        fun minutes(
            title: String,
            initial: String = "",
            optional: Boolean = false,
        ): PromptSpec =
            PromptSpec(title, if (optional) "Minutes (empty for none)" else "Minutes", initial, true) {
                if (!(it.isBlank() && optional) && Input.parseMinutes(it) == null) "Enter 1 to 1440 minutes" else null
            }
    }
}

/** Saves the quick-add draft over a configuration change (rotation, A25) as a list of strings. */
internal class DraftSaver(
    private val initial: QuickAddDraft,
) : Saver<QuickAddDraft, List<String>> {
    override fun SaverScope.save(value: QuickAddDraft): List<String> =
        listOf(
            value.title,
            value.kind.name,
            value.start,
            value.minutes,
            value.target,
            value.repeat.kind.name,
            value.repeat.n,
            value.repeat.weekdays.joinToString(",") { it.name },
            value.projectId.orEmpty(),
            value.priority.toString(),
        )

    override fun restore(value: List<String>): QuickAddDraft {
        val weekdays =
            value[WEEKDAYS]
                .split(",")
                .filter { it.isNotEmpty() }
                .map { DayOfWeek.valueOf(it) }
                .toSet()
        return initial.copy(
            title = value[TITLE],
            kind = ItemKind.valueOf(value[KIND]),
            repeat = RepeatDraft(RepeatKind.valueOf(value[REPEAT_KIND]), weekdays, value[REPEAT_N]),
            start = value[START],
            minutes = value[MINUTES],
            target = value[TARGET],
            projectId = value[PROJECT].ifEmpty { null },
            priority = value[PRIORITY].toInt(),
        )
    }

    private companion object {
        const val TITLE = 0
        const val KIND = 1
        const val START = 2
        const val MINUTES = 3
        const val TARGET = 4
        const val REPEAT_KIND = 5
        const val REPEAT_N = 6
        const val WEEKDAYS = 7
        const val PROJECT = 8
        const val PRIORITY = 9
    }
}
