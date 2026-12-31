@file:OptIn(ExperimentalTestApi::class)
@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod", "TooManyFunctions")

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import com.kyle.planner.domain.Item
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private val ONE = UiTags.option("This one")
private val FOLLOWING = UiTags.option("This and following")
private val ALL = UiTags.option("All in series")

/**
 * Tester round 2 (T-036): typed name and notes, and the waiting question, across screen recreation. No text may land
 * on another item or date, and nothing is stored before the question is answered.
 */
class TesterSeriesRotationUiTest {
    private fun Phone.add(title: String): Item =
        data {
            Commands.quickAdd(this, QuickAddDraft(title = title, repeat = RepeatDraft(RepeatKind.DAILY), start = "09:00"), THU)
        }

    private fun Phone.stored(item: Item) = data { planner.items.get(item.id) }

    private fun Phone.shown(
        item: Item,
        offset: Int,
    ) = data {
        planning.days
            .day(uiDay(offset))
            .lines
            .single { it.item.id == item.id }
            .item
            .let { it.title to it.notes }
    }

    private fun Phone.week(item: Item) = (0..2).map { shown(item, it) }

    private fun Phone.asked() = exists(hasTestTag(ONE)) || exists(hasTestTag(FOLLOWING))

    private fun Phone.done(tag: String) {
        ui.onNodeWithTag(tag).performImeAction()
        ui.waitForIdle()
    }

    private fun Phone.field(
        tag: String,
        text: String,
    ) {
        awaitTag(tag)
        ui.onNodeWithTag(tag).assertTextContains(text)
    }

    private fun Phone.waitStored(check: () -> Boolean) = ui.waitUntil(timeoutMillis = 5_000, condition = check)

    @Test
    fun rotatedTwiceTheQuestionIsStillThereAndApplies() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.TITLE_FIELD, "Study")
            done(UiTags.TITLE_FIELD)
            awaitText("Change name")

            recreate()
            recreate()
            awaitText("Read → Study")
            field(UiTags.TITLE_FIELD, "Study")
            ui.onNodeWithTag(ONE).assertIsSelected()
            tap(ALL)
            tapText("Apply")
            waitStored { stored(item)?.title == "Study" }
            field(UiTags.TITLE_FIELD, "Study")

            tap(UiTags.UNDO)
            waitStored { stored(item)?.title == "Read" }
            field(UiTags.TITLE_FIELD, "Read")
            tap(UiTags.REDO)
            waitStored { stored(item)?.title == "Study" }
            field(UiTags.TITLE_FIELD, "Study")
            assertFalse(asked())
        }

    @Test
    fun cancelAfterRotationPutsTheOldTextBackAndTypingAgainStillAsks() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            val before = data { planning.days.day(THU) }.lines.map { it.occurrence }
            type(UiTags.NOTES_FIELD, "Chapter 2")
            tap(UiTags.BACK)
            awaitText("Change notes")
            tapText("Cancel")
            awaitTag(RowTags.row(item.id))

            tap(RowTags.row(item.id))
            type(UiTags.TITLE_FIELD, "Study")
            done(UiTags.TITLE_FIELD)
            awaitText("Change name")
            recreate()
            awaitText("Change name")
            tapText("Cancel")
            awaitGone(hasTestTag(ONE))
            field(UiTags.TITLE_FIELD, "Read")
            recreate()
            field(UiTags.TITLE_FIELD, "Read")
            assertFalse(asked())
            assertEquals("Read", stored(item)?.title)
            assertEquals("", stored(item)?.notes)
            assertEquals(before, data { planning.days.day(THU) }.lines.map { it.occurrence })

            type(UiTags.TITLE_FIELD, "Study")
            done(UiTags.TITLE_FIELD)
            awaitText("Change name")
        }

    @Test
    fun textTypedOnOneDayIsAppliedToThatDayOnlyAndShowsOnNoOther() =
        onPhone {
            val item = add("Read")
            tap(UiTags.DAY_NEXT)
            tap(RowTags.row(item.id))
            type(UiTags.NOTES_FIELD, "Only Friday")

            recreate()
            field(UiTags.NOTES_FIELD, "Only Friday")
            tap(UiTags.BACK)
            awaitText("Change notes")
            recreate()
            awaitText("Change notes")
            ui.onNodeWithTag(ONE).assertIsSelected()
            tapText("Apply")
            waitStored { shown(item, 1).second == "Only Friday" }
            assertEquals(listOf("Read" to "", "Read" to "Only Friday", "Read" to ""), week(item))

            // another day of the same item, after all that
            tap(UiTags.DAY_PREV)
            tap(RowTags.row(item.id))
            field(UiTags.NOTES_FIELD, "")
            recreate()
            field(UiTags.NOTES_FIELD, "")
            tap(UiTags.BACK)
            assertFalse(asked())
        }

    @Test
    fun textTypedForOneItemNeverLandsOnAnother() =
        onPhone {
            val parent = add("Parent")
            val child = data { Commands.addSubtask(this, parent, "Child") }
            val other = add("Other")
            tap(RowTags.row(parent.id))
            type(UiTags.TITLE_FIELD, "Parent renamed")
            // leaving for the subtask's page asks about the parent
            tapText("Child")
            awaitText("Parent → Parent renamed")
            recreate()
            awaitText("Parent → Parent renamed")
            field(UiTags.TITLE_FIELD, "Child")
            tap(ALL)
            tapText("Apply")
            waitStored { stored(parent)?.title == "Parent renamed" }
            assertEquals("Child", stored(child)?.title)
            field(UiTags.TITLE_FIELD, "Child")
            tap(UiTags.BACK)
            field(UiTags.TITLE_FIELD, "Parent renamed")
            tap(UiTags.BACK)

            tap(RowTags.row(other.id))
            type(UiTags.NOTES_FIELD, "For the other one")
            recreate()
            // wait for the page: its top bar, with Back, shows a moment before its fields are read back
            field(UiTags.NOTES_FIELD, "For the other one")
            tap(UiTags.BACK)
            awaitText("Change notes")
            recreate()
            tap(ALL)
            tapText("Apply")
            waitStored { stored(other)?.notes == "For the other one" }
            assertEquals("", stored(parent)?.notes)
            assertEquals("", stored(child)?.notes)
        }

    @Test
    fun anItemDeletedWhileItsQuestionWaitsIsNotWritten() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.TITLE_FIELD, "Study")
            done(UiTags.TITLE_FIELD)
            awaitText("Change name")
            data { planner.items.delete(item.id) }
            recreate()
            awaitText("Change name")

            tap(ALL)
            tapText("Apply")
            awaitGone(hasTestTag(ALL))
            tick(1_000)

            assertEquals(null, stored(item))
            data { planner.writer.undo() }
            data { planner.writer.undo() }
            assertEquals(null, stored(item)?.title?.takeIf { it == "Study" }, "the deleted item was renamed")
        }

    @Test
    fun aStateThatWentThroughAParcelGivesTheSameQuestionAndText() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.TITLE_FIELD, "Study")
            done(UiTags.TITLE_FIELD)
            awaitText("Change name")

            recreate(copied = true)
            recreate(copied = true)
            awaitText("Read → Study")
            field(UiTags.TITLE_FIELD, "Study")
            tapText("Apply")
            waitStored { shown(item, 0).first == "Study" }
            assertEquals("Read" to "", shown(item, 1))
        }
}
