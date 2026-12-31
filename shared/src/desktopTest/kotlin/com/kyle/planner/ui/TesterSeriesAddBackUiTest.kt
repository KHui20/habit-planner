@file:OptIn(ExperimentalTestApi::class)
@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod")

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tester (T-035, D72): on the real app, the item is deleted "from today on", added to today again and ticked. The
 * day then has both the line and the greyed "Deleted" one; Restore from the list and from the week gives back every
 * later day, keeps the tick and leaves one line.
 */
class TesterSeriesAddBackUiTest {
    private fun Phone.daily(start: String): Item =
        data {
            Commands.quickAdd(
                this,
                QuickAddDraft(title = "Read", repeat = RepeatDraft(RepeatKind.DAILY), start = start, minutes = "30"),
                THU,
            )
        }

    private fun Phone.lines(
        item: Item,
        offset: Int = 0,
    ) = data {
        planning.days
            .day(uiDay(offset))
            .lines
            .filter { it.item.id == item.id }
    }

    private fun Phone.deleteAddBackAndTick(item: Item) {
        data { planning.series.removeFollowing(item.id, THU) }
        tap(UiTags.NAV_PLAN)
        tap(UiTags.addToday(item.id))
        ui.waitUntil(timeoutMillis = 5_000) { lines(item).size == 1 }
        tap(UiTags.NAV_SETTINGS)
        tap(UiTags.SHOW_DELETED)
        tap(UiTags.NAV_TODAY)
        tap(RowTags.check(item.id))
        ui.waitUntil(timeoutMillis = 5_000) { lines(item).single().status == OccurrenceStatus.DONE }
    }

    private fun Phone.everythingIsBack(item: Item) {
        ui.waitUntil(timeoutMillis = 5_000) { lines(item, 1).size == 1 }
        assertEquals(OccurrenceStatus.DONE, lines(item).single().status)
        for (offset in 1..10) assertEquals(listOf(OccurrenceStatus.OPEN), lines(item, offset).map { it.status }, "day $offset")
    }

    private fun listRestore(start: String) =
        onPhone {
            val item = daily(start)
            awaitTag(RowTags.row(item.id))
            deleteAddBackAndTick(item)

            tap(RowTags.restore(item.id))

            everythingIsBack(item)
            awaitTag(RowTags.row(item.id))
            awaitGone(hasTestTag(RowTags.restore(item.id)))
        }

    @Test
    fun restoreInTheListNextToTheLineAddedAgain() = listRestore("09:00")

    @Test
    fun restoreInTheListNextToTheUntimedLineAddedAgain() = listRestore("")

    private fun calendarRestore(start: String) =
        onPhone(height = 1_400) {
            val item = daily(start)
            awaitTag(RowTags.row(item.id))
            deleteAddBackAndTick(item)

            tap(CalendarTags.MODE_CALENDAR)
            listOf(CalendarView.MONTH, CalendarView.DAY, CalendarView.WEEK).forEach {
                tap(CalendarTags.calendarView(it.name))
                ui.waitForIdle()
            }
            tap(CalendarTags.ghostChip(item.id, THU))
            awaitText("was deleted from this day")
            tapText("Restore")

            everythingIsBack(item)
            awaitGone(hasTestTag(CalendarTags.ghostChip(item.id, THU)))
        }

    @Test
    fun restoreInTheCalendarNextToTheTimedBlockAddedAgain() = calendarRestore("09:00")

    @Test
    fun restoreInTheCalendarNextToTheAllDayChipAddedAgain() = calendarRestore("")
}
