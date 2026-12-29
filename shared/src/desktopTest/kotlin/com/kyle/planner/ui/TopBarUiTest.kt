@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import kotlin.test.Test
import kotlin.test.assertTrue

private const val TOP_BAR = 130f

/** T-025 round 2: the top bars keep their words whole beside the new buttons. */
class TopBarUiTest {
    private fun sized(
        width: Int,
        height: Int,
        scale: Float,
        body: Phone.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = height) {
        val phone = Phone(this, scale)
        try {
            phone.body()
        } finally {
            phone.close()
        }
    }

    /** The top text [word] is on one line and has the width it needs. */
    private fun Phone.assertWhole(
        word: String,
        at: String,
    ) {
        ui.waitForIdle()
        val node =
            ui
                .onAllNodes(hasText(word), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .first { it.boundsInRoot.top < TOP_BAR }
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        val needs = layout.multiParagraph.maxIntrinsicWidth
        assertTrue(layout.lineCount == 1 && needs <= node.size.width + 0.5f, "$at: '$word' needs $needs, has ${node.size.width}")
    }

    @Test
    fun theProjectPageAndTheHabitPageKeepTheirTitlesWhole() {
        for (scale in listOf(1f, 1.5f, 2f)) {
            sized(320, 780, scale) {
                awaitTag(UiTags.FAB)
                data {
                    planner.projects.create(Project("p", "Garden", sortKey = "a"))
                    Commands.quickAdd(this, QuickAddDraft(title = "Water", projectId = "p"), THU)
                }
                await(hasText("Water"))
                tap(RowTags.row(id("Water")))
                awaitTag(UiTags.TITLE_FIELD)
                assertWhole("Task", "320dp x$scale")
                click(hasTestTag(UiTags.crumb("p")))
                awaitTag(UiTags.BACK)
                awaitGone(hasTestTag(UiTags.TITLE_FIELD))
                assertWhole("Plan", "project page 320dp x$scale")
                assertWhole("New project", "project page 320dp x$scale")
                ui.onAllNodes(hasTestTag(UiTags.UNDO)).onFirst().assertExists()
            }
            sized(320, 780, scale) {
                quickAdd("Run", "HABIT")
                tap(RowTags.row(id("Run")))
                awaitTag(UiTags.TITLE_FIELD)
                assertWhole("Habit", "320dp x$scale")
            }
        }
    }

    /** A phone on its side shares one row between the switches: the words of the List / Calendar switch stay whole. */
    @Test
    fun theSwitchesOfAPhoneOnItsSideKeepTheirWords() {
        for ((width, height) in listOf(560 to 336, 600 to 340, 640 to 360, 915 to 412)) {
            for (scale in listOf(1f, 1.3f, 2f)) {
                sized(width, height, scale) {
                    quickAdd("Task")
                    tap(CalendarTags.MODE_CALENDAR)
                    for (word in listOf("List", "Calendar", "Month", "Week", "Day")) assertWhole(word, "${width}dp x$scale")
                }
            }
        }
    }
}
