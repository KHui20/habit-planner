@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private val ONE = UiTags.option("This one")
private val FOLLOWING = UiTags.option("This and following")
private val ALL = UiTags.option("All in series")

/** T-035, D69: "Delete…" on a repeating item, on the real app. */
class SeriesUiTest {
    private fun Phone.daily(title: String = "Read"): Item =
        data {
            Commands.quickAdd(this, QuickAddDraft(title = title, repeat = RepeatDraft(RepeatKind.DAILY), start = "09:00"), THU)
        }

    private fun Phone.onDay(
        item: Item,
        offset: Int,
    ) = data {
        planning.days
            .day(uiDay(offset))
            .lines
            .any { it.item.id == item.id }
    }

    private fun Phone.liveTitles() =
        data {
            planner.items
                .observeAll()
                .first()
                .map { it.title }
        }

    @Test
    fun theRowMenuAsksWhichDaysAndThisOneIsPreselectedUndoableAndRestorable() =
        onPhone {
            val item = daily()
            awaitTag(RowTags.row(item.id))

            rowMenu("Read", "Delete…")
            awaitText("Delete “Read”?")
            awaitText("Repeats daily")
            awaitText("Only Thu, Dec 24")
            awaitText("Thu, Dec 24 onwards")
            awaitText("The whole item goes to the trash")
            awaitText("Logged time stays in Stats.")
            ui.onNodeWithTag(ONE).assertIsSelected()
            ui.onNodeWithTag(FOLLOWING).assertIsNotSelected()
            tapText("Delete")
            awaitGone(hasTestTag(RowTags.row(item.id)))
            assertFalse(onDay(item, 0))
            assertEquals(true, onDay(item, 1))

            tap(UiTags.UNDO)
            awaitTag(RowTags.row(item.id))
            tap(UiTags.REDO)
            awaitGone(hasTestTag(RowTags.row(item.id)))

            tap(UiTags.NAV_SETTINGS)
            tap(UiTags.SHOW_DELETED)
            tap(UiTags.NAV_TODAY)
            tap(RowTags.restore(item.id))
            awaitTag(RowTags.row(item.id))
            awaitText("Restored “Read”")
        }

    @Test
    fun cancelChangesNothingAndAnItemWithoutRepeatKeepsRemoveFromDay() =
        onPhone {
            val item = daily()
            val once = data { Commands.quickAdd(this, QuickAddDraft(title = "Once"), THU) }
            awaitTag(RowTags.row(item.id))

            tap(RowTags.more(once.id))
            awaitTag(UiTags.option("Remove from day"))
            assertFalse(exists(hasTestTag(UiTags.option("Delete…"))))
            tap(UiTags.option("Remove from day"))
            awaitGone(hasTestTag(RowTags.row(once.id)))

            rowMenu("Read", "Delete…")
            tap(FOLLOWING)
            tapText("Cancel")
            awaitGone(hasTestTag(FOLLOWING))
            assertEquals(true, onDay(item, 0))
            assertEquals(true, onDay(item, 5))
        }

    @Test
    fun thisAndFollowingSaysHowManyTickedDaysGoAndKeepsTheItemInPlan() =
        onPhone {
            val item = daily()
            data { planning.days.setStatus(item.id, uiDay(2), OccurrenceStatus.DONE) }
            awaitTag(RowTags.row(item.id))

            rowMenu("Read", "Delete…")
            awaitText("Thu, Dec 24 onwards, including 1 ticked day")
            tap(FOLLOWING)
            ui.onNodeWithTag(FOLLOWING).assertIsSelected()
            tapText("Delete")

            awaitGone(hasTestTag(RowTags.row(item.id)))
            assertFalse(onDay(item, 2))
            tap(UiTags.NAV_PLAN)
            awaitTag(UiTags.node(item.id))
        }

    @Test
    fun theItemPageAsksToo() =
        onPhone {
            val item = daily()
            tap(RowTags.row(item.id))
            tap(UiTags.DETAIL_MENU)
            tap(UiTags.option("Delete…"))
            awaitText("Repeats daily")
            tap(ALL)
            tapText("Delete")

            awaitGone(hasTestTag(RowTags.row(item.id)))
            assertEquals(emptyList(), liveTitles())
        }

    @Test
    fun theDialogStaysUsableOnASmallPhoneWithLargeText() =
        runDesktopComposeUiTest(width = 320, height = 560) {
            val phone = Phone(this, 2f, false)
            try {
                with(phone) {
                    val item = daily("A rather long habit name that wraps over lines")
                    data { planning.days.setStatus(item.id, THU, OccurrenceStatus.DONE) }
                    tap(RowTags.row(item.id))
                    tap(UiTags.DETAIL_MENU)
                    tap(UiTags.option("Delete…"))
                    awaitTag(ALL)
                    listOf(ONE, FOLLOWING, ALL).forEach {
                        ui
                            .onNodeWithTag(it)
                            .performScrollTo()
                            .assertIsDisplayed()
                            .assertHeightIsAtLeast(48.dp)
                    }
                    await(hasText("Cancel"))
                    ui.onNode(hasText("Cancel")).assertIsDisplayed()
                    ui.onNode(hasText("Delete")).assertIsDisplayed()
                    tap(FOLLOWING)
                    tapText("Delete")
                    ui.waitUntil(timeoutMillis = 5_000) { !onDay(item, 1) }
                }
            } finally {
                phone.close()
            }
        }
}
