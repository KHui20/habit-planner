@file:OptIn(ExperimentalTestApi::class)
@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod", "TooManyFunctions")

package com.kyle.planner.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val ONE = UiTags.option("This one")
private val FOLLOWING = UiTags.option("This and following")
private val ALL = UiTags.option("All in series")

/**
 * Tester (T-035, T-036): the which-days pop-ups on the real app: rotation, a narrow phone with large text, Cancel,
 * what never asks, and what the item page of a line pushed by cascade writes.
 */
class TesterSeriesPopupUiTest {
    private fun Phone.add(
        title: String,
        start: String = "09:00",
        minutes: String = "30",
        repeat: RepeatKind = RepeatKind.DAILY,
    ): Item =
        data {
            Commands.quickAdd(this, QuickAddDraft(title = title, repeat = RepeatDraft(repeat), start = start, minutes = minutes), THU)
        }

    private fun Phone.line(
        item: Item,
        offset: Int = 0,
    ) = data {
        planning.days
            .day(uiDay(offset))
            .lines
            .singleOrNull { it.item.id == item.id }
    }

    private fun Phone.stored(item: Item) = data { planner.items.get(item.id)!! }

    private fun Phone.starts(item: Item) = (0..2).map { line(item, it)?.start }

    private fun Phone.asked() = exists(hasTestTag(ONE)) || exists(hasTestTag(FOLLOWING))

    private fun Phone.fieldText(tag: String) =
        ui
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .let { config ->
                config
                    .firstOrNull { it.key.name == "EditableText" }
                    ?.value
                    .toString()
            }

    // ---------------- rotation ----------------

    @Test
    fun rotatingWhileTheNameQuestionIsOpenKeepsWhatWasTyped() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.TITLE_FIELD, "A long new name")
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performImeAction()
            awaitText("Change name")

            recreate()
            awaitTag(UiTags.TITLE_FIELD)

            val kept = asked() || fieldText(UiTags.TITLE_FIELD) == "A long new name" || stored(item).title == "A long new name"
            assertTrue(kept, "after rotation: no question, field '${fieldText(UiTags.TITLE_FIELD)}', stored '${stored(item).title}'")
        }

    @Test
    fun rotatingWhileTheQuestionAskedOnLeavingThePageIsOpenKeepsWhatWasTyped() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.NOTES_FIELD, "Chapter 2, pages 30 to 45")
            tap(UiTags.BACK)
            awaitText("Change notes")

            recreate()
            awaitTag(RowTags.row(item.id))

            assertTrue(asked() || stored(item).notes.isNotEmpty(), "the typed notes are gone and nothing asks about them")
        }

    @Test
    fun rotatingWhileStillTypingKeepsTheTextAndItIsStillAskedAbout() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.NOTES_FIELD, "Half a sent")

            recreate()
            awaitTag(UiTags.NOTES_FIELD)

            ui.onNodeWithTag(UiTags.NOTES_FIELD).assertTextContains("Half a sent")
            assertEquals("", stored(item).notes)
            tap(UiTags.BACK)
            awaitText("Change notes")
            tap(ALL)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { stored(item).notes == "Half a sent" }
        }

    @Test
    fun aParcelledStateKeepsTextThatIsStillBeingTyped() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.NOTES_FIELD, "Half a sent")

            recreate(copied = true)
            awaitTag(UiTags.NOTES_FIELD)

            ui.onNodeWithTag(UiTags.NOTES_FIELD).assertTextContains("Half a sent")
        }

    @Test
    fun rotatingAnItemThatDoesNotRepeatKeepsWhatWasTyped() =
        onPhone {
            val item = add("Once", repeat = RepeatKind.NONE)
            tap(RowTags.row(item.id))
            type(UiTags.NOTES_FIELD, "Half a sent")

            recreate()
            awaitTag(UiTags.NOTES_FIELD)

            ui.onNodeWithTag(UiTags.NOTES_FIELD).assertTextContains("Half a sent")
            ui.waitUntil(timeoutMillis = 5_000) { stored(item).notes == "Half a sent" }
        }

    // ---------------- leaving the app ----------------

    @Test
    fun pinTypedTextOfARepeatingItemIsNotSavedUntilTheQuestionIsAnswered() =
        onPhone {
            val item = add("Read")
            tap(RowTags.row(item.id))
            type(UiTags.NOTES_FIELD, "Typed and then the app was closed")
            tick(5_000)

            restart()

            // what happens today, for the report: 0.2.1 had saved this after 600 ms; now it is gone with the app
            assertEquals("", stored(item).notes)
        }

    // ---------------- small screen, large text ----------------

    /** The row or button is whole on screen (after scrolling to it) and, for a row, at least 48 dp high. */
    private fun Phone.reachable(
        matcher: androidx.compose.ui.test.SemanticsMatcher,
        width: Int,
        height: Int,
        row: Boolean,
    ) {
        await(matcher)
        val interaction = ui.onAllNodes(matcher).onFirst()
        runCatching { interaction.performScrollTo() }
        ui.waitForIdle()
        val node = interaction.fetchSemanticsNode()
        val shown = node.boundsInRoot
        val what = "${matcher.description} at $shown, size ${node.size}"
        assertTrue(shown.left >= 0 && shown.right <= width && shown.top >= 0 && shown.bottom <= height, "off screen: $what")
        assertEquals(node.size.height.toFloat(), shown.height, 1f, "cut off: $what")
        if (row) assertTrue(node.size.height >= 48, "under 48 dp: $what")
    }

    /** The row's menu by its action: at large text the + button may lie over it until the list is scrolled. */
    private fun Phone.menu(
        item: Item,
        entry: String,
    ) {
        awaitTag(RowTags.more(item.id))
        ui.onNodeWithTag(RowTags.more(item.id)).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
        tap(UiTags.option(entry))
    }

    private fun Phone.press(tag: String) {
        ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }

    private fun Phone.checkPopUp(
        width: Int,
        height: Int,
        confirm: String,
        options: List<String>,
    ) {
        options.forEach { reachable(hasTestTag(it), width, height, row = true) }
        reachable(hasText(confirm), width, height, row = false)
        reachable(hasText("Cancel"), width, height, row = false)
        // the last row can be picked
        tap(options.last())
    }

    private fun popUps(
        width: Int,
        height: Int,
        scale: Float,
    ) = onPhone(fontScale = scale, width = width, height = height) {
        val item = add("Read the quarterly report and answer every single comment in it")
        awaitTag(RowTags.row(item.id))
        val before =
            data {
                planning.days
                    .day(THU)
                    .lines
                    .map { it.item to it.occurrence }
            }

        menu(item, "Delete…")
        checkPopUp(width, height, "Delete", listOf(ONE, FOLLOWING, ALL))
        tapText("Cancel")
        awaitGone(hasTestTag(ONE))

        menu(item, "Edit time…")
        type(UiTags.START_FIELD, "07:00")
        // by its action: at this text size the old "Edit time" dialog (unchanged since 0.2.1) cuts its Save button off
        press(UiTags.SAVE)
        checkPopUp(width, height, "Apply", listOf(ONE, FOLLOWING, ALL))
        tapText("Cancel")
        awaitGone(hasTestTag(ONE))

        tap(RowTags.row(item.id))
        tap(UiTags.option("repeat"))
        tap(UiTags.option(RepeatKind.EVERY_N_DAYS.name))
        tapText("Save")
        checkPopUp(width, height, "Apply", listOf(FOLLOWING, ALL))
        tapText("Cancel")
        awaitGone(hasTestTag(FOLLOWING))

        assertEquals(
            before,
            data {
                planning.days
                    .day(THU)
                    .lines
                    .map { it.item to it.occurrence }
            },
            "Cancel wrote something",
        )
        assertEquals(
            1,
            data {
                planning.days
                    .day(uiDay(1))
                    .lines.size
            },
        )
    }

    @Test
    fun thePopUpsFitA320DpPhoneWithTheLargestText() = popUps(320, 640, 2f)

    @Test
    fun thePopUpsFitAPhoneHeldSidewaysWithLargeText() = popUps(640, 360, 1.5f)

    // ---------------- what never asks ----------------

    @Test
    fun oneDayActionsAndWholeItemSettingsNeverAsk() =
        onPhone {
            val item = add("Read")
            awaitTag(RowTags.row(item.id))

            tap(RowTags.check(item.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(item)?.status == OccurrenceStatus.DONE }
            assertFalse(asked())
            tap(RowTags.check(item.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(item)?.status == OccurrenceStatus.OPEN }
            tap(RowTags.timer(item.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(item)?.timer?.running == true }
            assertFalse(asked())
            tap(RowTags.timer(item.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(item)?.timer?.running == false }
            rowMenu("Read", "Skip")
            ui.waitUntil(timeoutMillis = 5_000) { line(item)?.status == OccurrenceStatus.SKIPPED }
            assertFalse(asked())
            rowMenu("Read", "Unskip")
            ui.waitUntil(timeoutMillis = 5_000) { line(item)?.status == OccurrenceStatus.OPEN }

            tap(RowTags.row(item.id))
            tap(UiTags.option("due"))
            tapText("OK")
            assertFalse(asked())
            ui.waitUntil(timeoutMillis = 5_000) { stored(item).dueDate == THU }
            tap(UiTags.BACK)
            assertFalse(asked())
        }

    // ---------------- drags ----------------

    @Test
    fun cancelAfterResizingARepeatingBlockPutsItsLengthBack() =
        onPhone(height = 1_400) {
            val item = add("Read", minutes = "60")
            tap(CalendarTags.MODE_CALENDAR)
            tap(CalendarTags.calendarView(CalendarView.DAY.name))
            val tag = CalendarTags.block(item.id, THU)
            awaitTag(tag)
            val before = ui.onNodeWithTag(tag).fetchSemanticsNode().size

            ui.onNodeWithTag(tag).performTouchInput {
                down(Offset(width * 0.7f, height - 3f))
                advanceEventTime(1_000)
                move()
                for (i in 1..8) moveTo(Offset(width * 0.7f, height - 3f + 96f * i / 8f))
                up()
            }
            ui.waitForIdle()
            awaitText("Change length")
            tapText("Cancel")
            awaitGone(hasTestTag(ONE))

            assertEquals(60, line(item)?.minutes)
            assertEquals(before, ui.onNodeWithTag(tag).fetchSemanticsNode().size)
        }

    // ---------------- ticking again on a day the item was deleted from ----------------

    private val refused = "This was deleted from this day. Add it to the day again to tick it"

    /** A parent with a daily subtask, deleted from today with [scope]; then the parent's page and the subtask's box. */
    private fun Phone.refusedSubtask(scope: String): Pair<Item, Item> {
        val parent = add("Parent")
        val child = data { Commands.addSubtask(this, parent, "Child") }
        data {
            Commands.setRepeat(this, child.id, RepeatDraft(RepeatKind.DAILY), THU)
            if (scope == "one") planning.series.removeOne(child.id, THU) else planning.series.removeFollowing(child.id, THU)
        }
        tap(RowTags.row(parent.id))
        tap(RowTags.check(child.id))
        awaitText(refused)
        assertEquals(null, line(child))
        return parent to child
    }

    private fun Phone.ticksFromTheParentPage(child: Item) {
        tap(RowTags.check(child.id))
        ui.waitUntil(timeoutMillis = 5_000) { line(child)?.status == OccurrenceStatus.DONE }
    }

    private fun aRefusedSubtaskCanBeAddedOnItsPage(scope: String) =
        onPhone {
            val (_, child) = refusedSubtask(scope)
            tapText("Child")
            tap(UiTags.addToday(child.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(child) != null }
            tap(UiTags.BACK)
            ticksFromTheParentPage(child)
        }

    @Test
    fun aSubtaskDeletedThisOneIsAddedAgainOnItsPage() = aRefusedSubtaskCanBeAddedOnItsPage("one")

    @Test
    fun aSubtaskDeletedFromTodayOnIsAddedAgainOnItsPage() = aRefusedSubtaskCanBeAddedOnItsPage("following")

    /** Without a repeat of its own any more, the subtask is listed in Plan by itself, "in Parent". */
    @Test
    fun aSubtaskDeletedFromTodayOnIsAddedAgainInPlan() =
        onPhone {
            val (_, child) = refusedSubtask("following")
            tap(UiTags.BACK)
            tap(UiTags.NAV_PLAN)
            tap(UiTags.addToday(child.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(child) != null }
            tap(UiTags.NAV_TODAY)
            tap(RowTags.check(child.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(child)?.status == OccurrenceStatus.DONE }
        }

    @Test
    fun aSubtaskDeletedThisOneIsBroughtBackByRestore() =
        onPhone {
            val (parent, child) = refusedSubtask("one")
            tap(UiTags.BACK)
            toggle(UiTags.SHOW_DELETED)
            tapText("Restore")
            ui.waitUntil(timeoutMillis = 5_000) { line(child) != null }
            tap(RowTags.row(parent.id))
            ticksFromTheParentPage(child)
        }

    @Test
    fun aTopLevelItemDeletedFromTodayOnIsAddedAgainInPlanAndTicked() =
        onPhone {
            val item = add("Read")
            data { planning.series.removeFollowing(item.id, THU) }
            tap(UiTags.NAV_PLAN)
            tap(UiTags.addToday(item.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(item) != null }
            tap(UiTags.NAV_TODAY)
            tap(RowTags.check(item.id))
            ui.waitUntil(timeoutMillis = 5_000) { line(item)?.status == OccurrenceStatus.DONE }
            assertEquals(null, line(item, 1))
        }

    // ---------------- cascade: the page shows the pushed start ----------------

    @Test
    fun theItemPageOfAPushedLineNeverWritesThePushedStartIntoTheSeries() =
        onPhone {
            val first = add("First", start = "09:00", minutes = "60")
            val pushed = add("Pushed", start = "10:00", minutes = "30")
            data {
                planning.timeline.setTimeFrame(first.id, THU, LocalTime(9, 45), 60)
            }
            val today = line(pushed)!!.start!!
            assertTrue(today > LocalTime(10, 0), "the arrangement did not push: $today")
            tap(RowTags.row(pushed.id))

            fun unchangedSeries(step: String) {
                assertEquals(LocalTime(10, 0), stored(pushed).defaultStartTime, "item start after $step")
                assertEquals(listOf(today, LocalTime(10, 0), LocalTime(10, 0)), starts(pushed), "days after $step")
            }

            // the time dialog shows the pushed start; saving it as it is writes nothing
            tap(UiTags.option("default_time"))
            tap(UiTags.SAVE)
            awaitGone(hasTestTag(UiTags.START_FIELD))
            assertFalse(asked())
            unchangedSeries("Save")

            type(UiTags.TITLE_FIELD, "Renamed")
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performImeAction()
            tap(ALL)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { stored(pushed).title == "Renamed" }
            unchangedSeries("a new name for all")

            tap(UiTags.option("default_time"))
            type(UiTags.MINUTES_FIELD, "45")
            tap(UiTags.SAVE)
            awaitText("Change length")
            tap(ALL)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { stored(pushed).defaultMinutes == 45 }
            unchangedSeries("a new length for all")

            tap(UiTags.option("default_time"))
            type(UiTags.MINUTES_FIELD, "20")
            tap(UiTags.SAVE)
            tap(FOLLOWING)
            tapText("Apply")
            ui.waitUntil(timeoutMillis = 5_000) { stored(pushed).defaultMinutes == 20 }
            unchangedSeries("a new length from today")

            tap(UiTags.option("repeat"))
            tap(UiTags.option(RepeatKind.EVERY_N_DAYS.name))
            tapText("Save")
            tap(ALL)
            tapText("Apply")
            awaitGone(hasTestTag(ALL))
            ui.waitForIdle()
            assertEquals(LocalTime(10, 0), stored(pushed).defaultStartTime, "item start after a new repeat")
        }
}
