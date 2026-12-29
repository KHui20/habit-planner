@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.kyle.planner.data.UndoHistory
import com.kyle.planner.ui.model.Messages
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals

/** T-025: the Undo and Redo buttons of the top bars, on the real app. */
class HistoryUiTest {
    private fun Phone.titles() =
        data {
            planner.items
                .observeAll()
                .first()
                .map { it.title }
        }

    private fun Phone.history(): UndoHistory = data { planner.writer.history }

    @Test
    fun everyTopBarHasTheButtonsAndTheyAreOffWithNothingToUndo() =
        onPhone {
            awaitTag(UiTags.UNDO)
            ui.onNodeWithTag(UiTags.UNDO).assertIsNotEnabled()
            ui.onNodeWithTag(UiTags.REDO).assertIsNotEnabled()
            listOf(CalendarTags.MODE_CALENDAR, UiTags.NAV_PLAN, UiTags.NAV_STATS, UiTags.NAV_SETTINGS).forEach {
                tap(it)
                awaitTag(UiTags.UNDO)
                awaitTag(UiTags.REDO)
            }
        }

    @Test
    fun anAddIsUndoneAndRedoneFromTheTopBar() =
        onPhone {
            quickAdd("Water plants")
            await(hasText("Water plants"))
            ui.onNodeWithTag(UiTags.UNDO).assertIsEnabled()

            tap(UiTags.UNDO)

            awaitGone(hasText("Water plants"))
            await(hasText(Messages.UNDONE))
            assertEquals(emptyList(), titles())
            tap(UiTags.REDO)
            await(hasText("Water plants"))
            await(hasText(Messages.REDONE))
        }

    @Test
    fun aTitleTypedJustBeforeUndoIsTheChangeUndone() =
        onPhone {
            quickAdd("Old")
            tap(RowTags.row(id("Old")))
            awaitTag(UiTags.TITLE_FIELD)
            val before = history().depth
            type(UiTags.TITLE_FIELD, "New")

            tap(UiTags.UNDO)

            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Old"))
            assertEquals(listOf("Old"), titles())
            assertEquals(before, history().depth)
            tap(UiTags.REDO)
            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("New"))
            assertEquals(listOf("New"), titles())
            // and leaving the page does not write an older text back
            tap(UiTags.UNDO)
            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Old"))
            tap(UiTags.BACK)
            await(hasText("Old"))
            ui.waitForIdle()
            assertEquals(listOf("Old"), titles())
        }

    @Test
    fun theAutosavesOfOneVisitAreOneStep() =
        onPhone {
            quickAdd("Task")
            val id = id("Task")
            tap(RowTags.row(id))
            awaitTag(UiTags.NOTES_FIELD)
            val before = history().depth

            fun notes() = data { planner.items.get(id)?.notes }
            for (part in listOf("one ", "two ", "three")) {
                ui.onNodeWithTag(UiTags.NOTES_FIELD).performTextInput(part)
                ui.mainClock.advanceTimeBy(1_000)
                ui.waitUntil(timeoutMillis = 5_000) { notes()?.endsWith(part) == true }
            }

            assertEquals(before + 1, history().depth)
            tap(UiTags.UNDO)
            ui.waitUntil(timeoutMillis = 5_000) { notes() == "" }
            ui.waitForIdle()
            ui.onNodeWithTag(UiTags.NOTES_FIELD).assertTextContains("")
        }

    /** Round 2: the page is reused for the next item, and what was still unsaved must stay with its own. */
    @Test
    fun textStillUnsavedWhenTheBreadcrumbIsTappedStaysWithItsItem() =
        onPhone {
            quickAdd("Parent")
            val parent = id("Parent")
            tap(RowTags.row(parent))
            tap(UiTags.ADD_SUBTASK)
            type(UiTags.PROMPT_FIELD, "Child")
            tapText("Save")
            await(hasText("Child"))
            click(hasText("Child"))
            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Child"))

            fun titlesNow() = titles().sorted()


            ui.mainClock.autoAdvance = false
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextReplacement("Kid")
            ui.mainClock.advanceTimeByFrame()
            ui.onNodeWithTag(UiTags.crumb(parent)).performClick()
            ui.mainClock.autoAdvance = true

            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Parent"))
            ui.waitUntil(timeoutMillis = 5_000) { titlesNow() == listOf("Kid", "Parent") }
            tap(UiTags.UNDO)
            ui.waitUntil(timeoutMillis = 5_000) { titlesNow() == listOf("Child", "Parent") }
        }

    @Test
    fun onAPhoneOnItsSideOneButtonOpensUndoAndRedo() =
        runDesktopComposeUiTest(width = 780, height = 360) {
            val phone = Phone(this, 1f)
            try {
                with(phone) {
                    quickAdd("Task")
                    tap(CalendarTags.MODE_CALENDAR)
                    tap(UiTags.HISTORY_MENU)
                    tap(UiTags.UNDO)
                    ui.waitUntil(timeoutMillis = 5_000) { titles().isEmpty() }
                    tap(UiTags.HISTORY_MENU)
                    tap(UiTags.REDO)
                    ui.waitUntil(timeoutMillis = 5_000) { titles() == listOf("Task") }
                }
            } finally {
                phone.close()
            }
        }
}
