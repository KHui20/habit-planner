package com.kyle.planner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.kyle.planner.data.ReplayResult
import com.kyle.planner.data.Writer
import com.kyle.planner.ui.model.Messages

/** The editors that may hold text not saved yet: Undo and Redo save it first, so that it is the latest change. */
class PendingEdits {
    private val editors = mutableListOf<suspend () -> Unit>()

    /** Adds [save]; the returned function takes it out again. */
    fun add(save: suspend () -> Unit): () -> Unit {
        editors += save
        return { editors -= save }
    }

    suspend fun save() = editors.toList().forEach { it() }

    private val askers = mutableListOf<() -> Boolean>()

    /** Adds [ask], which opens the question its unsaved text needs and says whether it did; see [add]. */
    fun addQuestion(ask: () -> Boolean): () -> Unit {
        askers += ask
        return { askers -= ask }
    }

    /** True if any editor had to ask: then that comes first, and nothing is undone or redone. */
    fun ask(): Boolean = askers.toList().map { it() }.any { it }
}

val LocalPendingEdits = staticCompositionLocalOf { PendingEdits() }

/** What the Undo and Redo buttons of every top bar do. */
class UndoControls(
    private val writer: Writer,
    private val actions: UiActions,
    private val pending: PendingEdits,
) {
    val history get() = writer.history

    /** A question about which days comes before Undo and Redo: one already waiting, or one unsaved text needs now. */
    private fun asking(): Boolean = pending.ask() || actions.questions.isNotEmpty()

    fun undo() =
        actions.run {
            if (asking()) return@run
            pending.save()
            when (writer.undo()) {
                ReplayResult.DONE -> actions.replace(Messages.UNDONE)
                ReplayResult.REFUSED -> actions.replace(Messages.CANNOT_UNDO)
                ReplayResult.NOTHING -> Unit
            }
        }

    fun redo() =
        actions.run {
            if (asking()) return@run
            pending.save()
            when (writer.redo()) {
                ReplayResult.DONE -> actions.replace(Messages.REDONE)
                ReplayResult.REFUSED -> actions.replace(Messages.CANNOT_REDO)
                ReplayResult.NOTHING -> Unit
            }
        }
}

val LocalUndo = compositionLocalOf<UndoControls?> { null }

/**
 * Undo and Redo for a top bar. [compact] (a phone on its side) is one button that opens both, so that the calendar's
 * shared row keeps its room.
 */
@Composable
internal fun UndoRedoButtons(compact: Boolean = false) {
    val controls = LocalUndo.current ?: return
    val stacks by controls.history.state.collectAsState()
    val canUndo = stacks.undo.isNotEmpty()
    val canRedo = stacks.redo.isNotEmpty()
    if (!compact) {
        IconButton(onClick = { controls.undo() }, enabled = canUndo, modifier = Modifier.testTag(UiTags.UNDO)) {
            Icon(PlannerIcons.undo, "Undo last change")
        }
        IconButton(onClick = { controls.redo() }, enabled = canRedo, modifier = Modifier.testTag(UiTags.REDO)) {
            Icon(PlannerIcons.redo, "Redo change")
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = canUndo || canRedo, modifier = Modifier.testTag(UiTags.HISTORY_MENU)) {
            Icon(PlannerIcons.undo, "Undo or redo")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Undo") },
                enabled = canUndo,
                onClick = {
                    open = false
                    controls.undo()
                },
                modifier = Modifier.testTag(UiTags.UNDO),
            )
            DropdownMenuItem(
                text = { Text("Redo") },
                enabled = canRedo,
                onClick = {
                    open = false
                    controls.redo()
                },
                modifier = Modifier.testTag(UiTags.REDO),
            )
        }
    }
}
