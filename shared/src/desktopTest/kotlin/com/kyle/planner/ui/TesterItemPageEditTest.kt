@file:Suppress("FunctionNaming")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-025 changed how the item page saves its text fields. Text still unsaved when the page changes to another item
 * belongs to the item it was typed on, and to no other.
 */
class TesterItemPageEditTest {
    /** A parent with one subtask; the app shows the subtask's page, reached through the parent's. */
    private fun Phone.openChildOfParent(): Pair<String, String> {
        awaitTag(UiTags.FAB)
        val ids =
            data {
                val parent = Commands.quickAdd(this, QuickAddDraft(title = "Parent"), THU)
                val child = Commands.addSubtask(this, parent, "Child")
                parent.id to child.id
            }
        await(hasTestTag(RowTags.row(ids.first)))
        ui.onAllNodes(hasTestTag(RowTags.row(ids.first))).onFirst().performClick()
        awaitTag(UiTags.TITLE_FIELD)
        await(hasText("Child"))
        click(hasText("Child") and !hasTestTag(UiTags.TITLE_FIELD))
        await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Child"))
        return ids
    }

    private fun Phone.stored(id: String) = data { planner.items.get(id)!!.let { it.title to it.notes } }

    /** Types into [field] and leaves with Back before the 600 ms autosave has run. */
    private fun Phone.typeAndGoBackAtOnce(
        field: String,
        text: String,
    ) {
        ui.mainClock.autoAdvance = false
        ui.onAllNodes(hasTestTag(field)).onFirst().performTextReplacement(text)
        ui.mainClock.advanceTimeByFrame()
        ui.onAllNodes(hasTestTag(UiTags.BACK)).onFirst().performClick()
        ui.mainClock.autoAdvance = true
        await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Parent"))
        repeat(5) {
            Thread.sleep(100)
            ui.mainClock.advanceTimeBy(1_000)
            ui.waitForIdle()
        }
    }

    @Test
    fun aTitleTypedOnASubtaskJustBeforeBackStaysWithTheSubtask() =
        onPhone {
            val (parent, child) = openChildOfParent()

            typeAndGoBackAtOnce(UiTags.TITLE_FIELD, "Buy milk")

            assertEquals("Parent" to "", stored(parent), "the parent was not edited")
            assertEquals("Buy milk" to "", stored(child))
        }

    @Test
    fun notesTypedOnASubtaskJustBeforeBackStayWithTheSubtask() =
        onPhone {
            val (parent, child) = openChildOfParent()

            typeAndGoBackAtOnce(UiTags.NOTES_FIELD, "two litres")

            assertEquals("Parent" to "", stored(parent), "the parent was not edited")
            assertEquals("Child" to "two litres", stored(child))
        }

    @Test
    fun aTitleTypedOnTheParentJustBeforeOpeningASubtaskStaysWithTheParent() =
        onPhone {
            val (parent, child) = openChildOfParent()
            tap(UiTags.BACK)
            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Parent"))
            await(hasText("Child"))

            ui.mainClock.autoAdvance = false
            ui.onAllNodes(hasTestTag(UiTags.TITLE_FIELD)).onFirst().performTextReplacement("Shopping")
            ui.mainClock.advanceTimeByFrame()
            ui.onAllNodes(hasText("Child")).onFirst().performClick()
            ui.mainClock.autoAdvance = true
            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Child"))
            repeat(5) {
                Thread.sleep(100)
                ui.mainClock.advanceTimeBy(1_000)
                ui.waitForIdle()
            }

            assertEquals("Child" to "", stored(child), "the subtask was not edited")
            assertEquals("Shopping" to "", stored(parent))
        }
}
