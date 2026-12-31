package com.kyle.planner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.data.TrashGroup
import com.kyle.planner.data.TrashRef
import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.Ghost
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.TrashMessages
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/** How grey a row of the trash is. */
internal const val GREYED = 0.55f

/** The lines deleted items had on [date]; nothing unless [show]. */
@Composable
internal fun rememberDeletedLines(
    env: AppEnv,
    date: LocalDate,
    show: Boolean,
): State<List<CalendarLine>> =
    rememberFlow(emptyList(), env, date, show) {
        if (show) {
            env.planning.calendar
                .observe(date, date, withDeleted = true)
                .map { range ->
                    range.days
                        .single()
                        .ghosts
                        .filter { it.ghost != Ghost.MOVED }
                }
        } else {
            flowOf(emptyList())
        }
    }

/** Restore of what was deleted together with [ref], and word of what happened. */
internal fun restore(
    env: AppEnv,
    actions: UiActions,
    ref: TrashRef,
) = actions.run { actions.say(TrashMessages.restored(env.planner.trash.restore(ref))) }

/** Restore of the line deleted from its day (and of the later ones deleted with it), and word of what happened. */
private fun restoreRemoved(
    host: DayHost,
    line: CalendarLine,
) = host.actions.run {
    val back =
        host.env.planning.series
            .restore(line.item.id, line.occurrence.date)
    host.actions.say(if (back) "Restored “${line.item.title}”" else TrashMessages.restored(RestoreResult.Gone))
}

/** The day's deleted lines, greyed, below everything else. */
@Composable
internal fun DeletedSection(
    host: DayHost,
    lines: List<CalendarLine>,
) {
    if (lines.isEmpty()) return
    SectionHeader("Deleted", inset = false)
    lines.forEach { line ->
        val id = line.item.id
        val time = Format.timeRange(line.occurrence.plannedStart, line.occurrence.plannedMinutes, line.occurrence.startDayOffset)
        TrashRow(line.item.title, time, id, {
            if (line.ghost == Ghost.REMOVED) restoreRemoved(host, line) else restore(host.env, host.actions, TrashRef(id))
        })
    }
}

/** A greyed row of the trash: [title], a [note] under it and, when [onRestore] is given, Restore. */
@Composable
internal fun TrashRow(
    title: String,
    note: String?,
    id: String,
    onRestore: (() -> Unit)?,
    indent: Int = 0,
) {
    Column(Modifier.testTag(RowTags.deleted(id))) {
        Row(
            Modifier.fillMaxWidth().padding(start = (16 + indent * 20).dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).alpha(GREYED).padding(vertical = 8.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (onRestore != null) {
                TextButton(onClick = onRestore, modifier = Modifier.testTag(RowTags.restore(id))) { Text("Restore") }
            }
        }
        HorizontalDivider()
    }
}

/** What a greyed line of the week offers: Undo move for a moved one, Restore for a deleted one. */
@Composable
internal fun HiddenLineDialog(
    host: DayHost,
    line: CalendarLine,
    onDismiss: () -> Unit,
) {
    val id = line.item.id
    val title = line.item.title
    if (line.ghost == Ghost.DELETED) {
        ConfirmDialog("“$title” is deleted", "Restore brings it back, with everything deleted with it.", "Restore", {
            restore(host.env, host.actions, TrashRef(id))
        }, onDismiss)
    } else if (line.ghost == Ghost.REMOVED) {
        val body = "Restore brings it back, with any later days deleted along with it."
        ConfirmDialog("“$title” was deleted from this day", body, "Restore", { restoreRemoved(host, line) }, onDismiss)
    } else {
        val to = line.occurrence.movedTo?.let { Dates.shortDate(it) } ?: "another day"
        ConfirmDialog("“$title” was moved", "It was moved to $to.", "Undo move", {
            host.actions.run {
                if (!host.env.planning.days
                        .undoMove(id, line.occurrence.date)
                ) {
                    host.actions.say("Can't undo")
                }
            }
        }, onDismiss)
    }
}

@Composable
internal fun rememberTrash(
    env: AppEnv,
    show: Boolean,
): State<List<TrashGroup>> =
    rememberFlow(emptyList(), env, show) {
        if (show) {
            env.planner.trash
                .observe()
                .map { it.groups() }
        } else {
            flowOf(emptyList())
        }
    }

/**
 * The trash at the end of the list, the latest delete first: what was deleted together is listed together, with one
 * Restore for all of it on its first row.
 */
@Composable
internal fun PlanTrash(
    host: PlanHost,
    groups: List<TrashGroup>,
) {
    if (groups.isEmpty()) return
    SectionHeader("Deleted", inset = false)
    groups.forEach { group ->
        group.members.forEach { member ->
            key("trash", member.ref) {
                val root = member.ref == group.root
                val kind =
                    when {
                        member.ref.isProject -> "Project"
                        member.item?.kind == ItemKind.HABIT -> "Habit"
                        else -> null
                    }
                val blocked = group.blockedByTitle?.takeIf { root }?.let(TrashMessages::restoreFirst)
                val note = listOfNotNull(kind, blocked).joinToString(" · ").ifEmpty { null }
                val onRestore = if (root) ({ restore(host.env, host.actions, group.root) }) else null
                TrashRow(member.title, note, member.ref.id, onRestore, member.depth)
            }
        }
    }
}
