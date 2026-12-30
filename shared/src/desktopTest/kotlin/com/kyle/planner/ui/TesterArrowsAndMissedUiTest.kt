@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.QuickAddDraft
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T-029 (the fold arrows as drawn) and T-031 (a tap on a Missed task). */
class TesterArrowsAndMissedUiTest {
    /** Which way the chevron drawn in the button points, read from its pixels. */
    private fun Phone.pointing(tag: String): String {
        ui.waitForIdle()
        val pixels = ui.onNodeWithTag(tag).captureToImage().toPixelMap()
        val ground = pixels[1, 1]
        val ink =
            (0 until pixels.width).flatMap { x ->
                (0 until pixels.height)
                    .filter { y -> abs(pixels[x, y].luminance() - ground.luminance()) > 0.2f }
                    .map { y -> x to y }
            }
        val xs = ink.map { it.first }
        val ys = ink.map { it.second }
        val width = xs.max() - xs.min()
        val height = ys.max() - ys.min()
        val tipRight = ink.filter { it.first == xs.max() }.map { it.second }.average()
        val tipDown = ink.filter { it.second == ys.max() }.map { it.first }.average()
        val middleY = (ys.max() + ys.min()) / 2.0
        val middleX = (xs.max() + xs.min()) / 2.0
        return when {
            height > width && abs(tipRight - middleY) <= 2 -> "right"
            width > height && abs(tipDown - middleX) <= 2 -> "down"
            else -> "other: ${width}x$height"
        }
    }

    @Test
    fun aHiddenListsArrowPointsRightAndAShownOnesDownWithTheSameLabels() =
        onPhone {
            val (project, parent) =
                data {
                    val project = Commands.createProject(this, "Garden")!!
                    val parent = Commands.quickAdd(this, QuickAddDraft(title = "dig", projectId = project.id, placeOnDay = false), THU)
                    Commands.addSubtask(this, parent, "spade")
                    project.id to parent.id
                }
            tap(UiTags.NAV_PLAN)
            val list = UiTags.projectArrow(project)
            val subtasks = UiTags.toggle(parent)
            awaitTag(list)
            awaitTag(subtasks)
            repeat(2) {
                for (tag in listOf(subtasks, list)) {
                    val before = pointing(tag)
                    val hidden = exists(hasContentDescription("Show", substring = true) and hasAnyAncestor(hasTestTag(tag)))
                    assertEquals(if (hidden) "right" else "down", before, tag)
                    tap(tag)
                    assertEquals(if (hidden) "down" else "right", pointing(tag), "$tag after a tap")
                }
                // the list last folded the project away: open it again for the subtask arrow
                if (!exists(hasTestTag(subtasks))) tap(list)
                awaitTag(subtasks)
            }
            assertTrue(exists(hasContentDescription("Hide tasks of Garden")) || exists(hasContentDescription("Show tasks of Garden")))
        }

    @Test
    fun aTapOnAMissedRowFarDownShowsThatDayFromItsTopAndWritesNothing() =
        onPhone {
            val (old, older) =
                data {
                    repeat(25) { Commands.quickAdd(this, QuickAddDraft(title = "today $it"), THU) }
                    repeat(3) { Commands.quickAdd(this, QuickAddDraft(title = "that day $it"), uiDay(-9)) }
                    val older = Commands.quickAdd(this, QuickAddDraft(title = "older"), uiDay(-40)).id
                    Commands.quickAdd(this, QuickAddDraft(title = "old"), uiDay(-9)).id to older
                }
            val log = data { planner.changes.all().size }
            awaitTag(RowTags.missed(old))
            ui.onNodeWithTag(RowTags.missed(old)).performScrollTo()
            ui.waitForIdle()
            ui.onNodeWithTag(RowTags.missed(old)).performTouchInput { click(centerLeft.copy(x = 30f)) }
            ui.waitForIdle()
            await(hasTestTag(UiTags.DAY_TITLE) and hasText(Dates.dayTitle(uiDay(-9), THU)))
            awaitTag(RowTags.row(old))
            assertEquals(log, data { planner.changes.all().size }, "the tap wrote")
            // the day is read from its top, not from where today's Missed rows were
            ui.onNodeWithTag(RowTags.row(id("that day 0"))).assertIsDisplayed()

            ui.onNodeWithTag(RowTags.check(old)).performScrollTo().performTouchInput { click(center) }
            ui.waitUntil("ticked there", 5_000) {
                data {
                    planning.days
                        .day(uiDay(-9))
                        .lines
                        .first { it.item.id == old }
                        .status
                } == OccurrenceStatus.DONE
            }
            tapText("Today")
            awaitTag(RowTags.missed(older))
            awaitGone(hasTestTag(RowTags.missed(old)))

            // the button moves the task and stays on today
            val before = data { planner.changes.all().size }
            tap(RowTags.missedMove(older))
            awaitTag(RowTags.row(older))
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Today"))
            assertTrue(data { planner.changes.all().size } > before)
            tap(UiTags.UNDO)
            awaitTag(RowTags.missed(older))
        }
}
