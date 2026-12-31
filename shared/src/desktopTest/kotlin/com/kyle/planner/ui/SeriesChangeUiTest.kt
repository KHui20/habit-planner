@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTouchInput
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

/** T-036, D70: changes to a repeating item ask which days, on the real app. */
class SeriesChangeUiTest {
    private fun Phone.add(
        title: String,
        repeat: RepeatKind = RepeatKind.DAILY,
    ): Item =
        data {
            Commands.quickAdd(this, QuickAddDraft(title = title, repeat = RepeatDraft(repeat), start = "09:00"), THU)
        }

    private fun Phone.line(
        item: Item,
        offset: Int,
    ) = data {
        planning.days
            .day(uiDay(offset))
            .lines
            .single { it.item.id == item.id }
    }

    private fun Phone.hours(item: Item) = listOf(0, 1, 2).map { line(item, it).start?.hour }

    private fun Phone.titles(item: Item) = listOf(0, 1, 2).map { line(item, it).item.title }

    private fun Phone.stored(item: Item) = data { planner.items.get(item.id)!! }

    private fun Phone.editStart(
        title: String,
        start: String,
    ) {
        rowMenu(title, "Edit time…")
        type(UiTags.START_FIELD, start)
        tap(UiTags.SAVE)
    }

    @Test
    fun editTimeAsksWithThisOnePreselectedAndCancelChangesNothing() =
        onPhone {
            val item = add("Read")
            awaitTag(RowTags.row(item.id))

            editStart("Read", "07:00")
            awaitText("Change start time")
            awaitText("Read: 09:00 → 07:00")
            awaitText("Only Thu, Dec 24")
            ui.onNodeWithTag(ONE).assertIsSelected()
            tapText("Cancel")
            awaitGone(hasTestTag(ONE))
            assertEquals(listOf(9, 9, 9), hours(item))

            editStart("Read", "07:00")
            tap(FOLLOWING)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { hours(item) == listOf(7, 7, 7) }
            tap(UiTags.UNDO)
            ui.waitUntil(timeoutMillis = 5_000) { hours(item) == listOf(9, 9, 9) }
        }

    @Test
    fun aQuestionThatOutlivedTheScreenIsStillCancelledOrApplied() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.TITLE_FIELD, "Study")
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performImeAction()
            awaitText("Read → Study")

            recreate()
            recreate(copied = true)
            awaitText("Read → Study")
            tapText("Cancel")
            awaitGone(hasTestTag(ONE))
            ui.onNodeWithTag(UiTags.TITLE_FIELD).assertTextContains("Read")

            type(UiTags.TITLE_FIELD, "Study")
            tap(UiTags.BACK)
            awaitText("Read → Study")
            recreate()
            tap(ALL)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { stored(item).title == "Study" }
            awaitGone(hasTestTag(ALL))
        }

    @Test
    fun anUnchangedTimeAndAnItemWithoutRepeatNeverAsk() =
        onPhone {
            val item = add("Read")
            val once = add("Once", RepeatKind.NONE)
            awaitTag(RowTags.row(item.id))

            editStart("Read", "09:00")
            awaitGone(hasTestTag(UiTags.START_FIELD))
            assertFalse(exists(hasTestTag(ONE)))

            editStart("Once", "07:00")
            ui.waitUntil(timeoutMillis = 5_000) { line(once, 0).start?.hour == 7 }
            assertFalse(exists(hasTestTag(ONE)))
        }

    @Test
    fun aNameIsAskedAboutWhenTheFieldIsLeftAndCancelPutsTheOldOneBack() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))

            type(UiTags.TITLE_FIELD, "Study")
            tick(2_000)
            assertEquals("Read", stored(item).title)
            assertFalse(exists(hasTestTag(ONE)))
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performImeAction()
            awaitText("Change name")
            awaitText("Read → Study")
            tapText("Cancel")
            awaitGone(hasTestTag(ONE))
            ui.onNodeWithTag(UiTags.TITLE_FIELD).assertTextContains("Read")

            type(UiTags.TITLE_FIELD, "Study")
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performImeAction()
            tap(ALL)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { stored(item).title == "Study" }
            assertEquals(listOf("Study", "Study", "Study"), titles(item))
        }

    @Test
    fun leavingThePageAsksOnceAndUndoAsksBeforeItUndoesAnything() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))

            type(UiTags.NOTES_FIELD, "Chapter 2")
            tap(UiTags.UNDO)
            awaitText("Change notes")
            assertEquals("Read", stored(item).title)
            tapText("Cancel")
            awaitGone(hasTestTag(ONE))

            type(UiTags.TITLE_FIELD, "Study")
            tap(UiTags.BACK)
            awaitText("Change name")
            tap(FOLLOWING)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { stored(item).title == "Study" }
            assertFalse(exists(hasTestTag(ONE)))
        }

    @Test
    fun theItemPageAsksForTheReminderTargetAndDefaultTime() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))

            tap(UiTags.option("default_time"))
            type(UiTags.START_FIELD, "07:00")
            tap(UiTags.SAVE)
            awaitText("Change start time")
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { hours(item) == listOf(7, 9, 9) }
            // the page is today's: it shows what today has, the item keeps its own
            awaitText("07:00")
            assertEquals(9, stored(item).defaultStartTime?.hour)
        }

    @Test
    fun changingRepeatOffersTwoChoicesOnly() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))

            tap(UiTags.option("repeat"))
            tap(UiTags.option(RepeatKind.EVERY_N_DAYS.name))
            tapText("Save")

            awaitText("Change repeat")
            assertFalse(exists(hasTestTag(ONE)))
            ui.onNodeWithTag(FOLLOWING).assertIsSelected()
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) {
                data {
                    planning.days
                        .day(uiDay(1))
                        .lines
                        .none { it.item.id == item.id }
                }
            }
        }

    @Test
    fun draggingARepeatingBlockToAnotherTimeAsksAndCancelPutsItBack() =
        onPhone {
            val item = add("Read")
            tap(CalendarTags.MODE_CALENDAR)
            tap(CalendarTags.calendarView(CalendarView.DAY.name))
            awaitTag(CalendarTags.block(item.id, THU))

            drag(item, hours = 2)
            awaitText("Change start time")
            tapText("Cancel")
            awaitGone(hasTestTag(ONE))
            assertEquals(listOf(9, 9, 9), hours(item))

            drag(item, hours = 2)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { hours(item) == listOf(11, 9, 9) }
        }

    private fun Phone.drag(
        item: Item,
        hours: Int,
    ) {
        ui.onNodeWithTag(CalendarTags.block(item.id, THU)).performTouchInput {
            down(Offset(centerX, 4f))
            advanceEventTime(1_000)
            move()
            for (i in 1..8) moveTo(Offset(centerX, 4f + HOUR * hours * i / 8f))
            up()
        }
        ui.waitForIdle()
    }

    private companion object {
        /** Height of one hour of the day grid. */
        const val HOUR = 96f
    }
}
