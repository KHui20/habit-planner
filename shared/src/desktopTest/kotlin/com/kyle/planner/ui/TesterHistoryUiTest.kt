@file:Suppress(
    "CyclomaticComplexMethod",
    "LongMethod",
    "ReturnCount",
    "TooGenericExceptionCaught",
    "SwallowedException",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth",
    "LargeClass",
    "TooManyFunctions",
    "MaxLineLength",
    "FunctionNaming",
)
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.coroutines.flow.first
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/** T-025: the buttons on a small phone with large text, and screens whose item or project Undo takes away. */
class TesterHistoryUiTest {
    private val shots = File("build/tester-shots").also { it.mkdirs() }

    private fun Phone.shot(name: String) {
        ui.waitForIdle()
        ImageIO.write(
            ui
                .onAllNodes(isRoot())
                .onLast()
                .captureToImage()
                .toAwtImage(),
            "png",
            File(shots, "$name.png"),
        )
    }

    /**
     * Data set up by the test itself. Only call while no write of the app is under way: the test thread blocks here,
     * and an app write needs that thread to finish and give up the writer's lock.
     */
    private fun Phone.arrange(block: suspend AppEnv.() -> Unit) {
        ui.waitForIdle()
        data {
            block()
            Unit
        }
    }

    private fun Phone.titles() =
        data {
            planner.items
                .observeAll()
                .first()
                .map { it.title }
        }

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

    /** Each button is wholly on screen and at least 48 dp (density 1) to touch; no top text is cut. */
    private fun Phone.checkTopBar(
        screen: String,
        width: Int,
        tags: List<String>,
        problems: MutableList<String>,
    ) {
        ui.waitForIdle()
        for (tag in tags) {
            val nodes = ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
            if (nodes.size != 1) {
                problems += "$screen: ${nodes.size} nodes tagged $tag"
                continue
            }
            val node = nodes.single()
            val bounds = node.boundsInRoot
            val touch = node.touchBoundsInRoot
            if (bounds.left < 0 || bounds.right > width || bounds.width < 1) problems += "$screen: $tag off screen $bounds"
            if (touch.width < 47.5f || touch.height < 47.5f) problems += "$screen: $tag touch $touch"
        }
        val root = ui.onAllNodes(isRoot(), useUnmergedTree = true).onFirst().fetchSemanticsNode()

        fun walk(node: SemanticsNode) {
            val results = mutableListOf<TextLayoutResult>()
            node.config
                .getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(results)
            val layout = results.firstOrNull()
            if (layout != null && node.boundsInRoot.top < TOP_BAR) {
                val text = layout.layoutInput.text.text
                val cut = (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
                val broken = layout.lineCount > 1 && ' ' !in text
                if (cut || broken) problems += "$screen: top text '$text' lines=${layout.lineCount} cut=$cut ${node.boundsInRoot}"
            }
            node.children.forEach(::walk)
        }
        walk(root)
    }

    private fun tour(
        width: Int,
        height: Int,
        scale: Float,
        compact: Boolean,
    ) = sized(width, height, scale) {
        val label = "${width}x${height}_$scale"
        val problems = mutableListOf<String>()
        val pair = listOf(UiTags.UNDO, UiTags.REDO)
        // arranged while the app has no write under way (see the note on arrange)
        awaitTag(UiTags.FAB)
        arrange {
            planner.projects.create(Project("p", "Home renovation", sortKey = "a"))
            Commands.quickAdd(this, QuickAddDraft(title = "Water the plants", projectId = "p"), THU)
        }
        await(hasText("Water the plants"))
        checkTopBar("today", width, pair, problems)
        shot("${label}_today")
        tap(RowTags.row(id("Water the plants")))
        awaitTag(UiTags.TITLE_FIELD)
        checkTopBar("detail", width, pair + UiTags.BACK + UiTags.DETAIL_MENU, problems)
        shot("${label}_detail")
        click(hasTestTag(UiTags.crumb("p")))
        ui.waitUntil(timeoutMillis = 5_000) { ui.onAllNodes(hasTestTag(UiTags.TITLE_FIELD)).fetchSemanticsNodes().isEmpty() }
        awaitTag(UiTags.BACK)
        checkTopBar("project page", width, pair + UiTags.BACK, problems)
        shot("${label}_project")
        tap(UiTags.BACK)
        awaitTag(UiTags.TITLE_FIELD)
        tap(UiTags.BACK)
        tap(CalendarTags.MODE_CALENDAR)
        for (view in listOf("Day", "Week", "Month")) {
            click(hasText(view))
            checkTopBar("calendar $view", width, if (compact) listOf(UiTags.HISTORY_MENU) else pair, problems)
            shot("${label}_calendar_$view")
        }
        tap(UiTags.NAV_PLAN)
        checkTopBar("plan", width, pair, problems)
        shot("${label}_plan")
        tap(UiTags.NAV_STATS)
        checkTopBar("stats", width, pair, problems)
        shot("${label}_stats")
        tap(UiTags.NAV_SETTINGS)
        checkTopBar("settings", width, pair, problems)
        shot("${label}_settings")
        println("LAYOUT $label:\n" + problems.joinToString("\n"))
    }

    @Test
    fun smallPortraitPhoneWithDoubleText() = tour(360, 740, 2f, compact = false)

    @Test
    fun smallPortraitPhoneWithNormalText() = tour(360, 640, 1f, compact = false)

    @Test
    fun phoneOnItsSideWithDoubleText() = tour(640, 360, 2f, compact = true)

    @Test
    fun widePhoneOnItsSide() = tour(780, 360, 1f, compact = true)

    @Test
    fun undoingTheAddOfTheOpenItemClosesItsPageAndRedoBringsItBack() =
        onPhone {
            awaitTag(UiTags.FAB)
            val item =
                data {
                    val added = Commands.quickAdd(this, QuickAddDraft(title = "Short lived"), THU)
                    planner.writer.history.clear()
                    planner.items.update(added.id) { it.copy(notes = "x") }
                    added.id
                }
            await(hasText("Short lived"))
            tap(RowTags.row(item))
            awaitTag(UiTags.TITLE_FIELD)
            tap(UiTags.UNDO)
            ui.waitUntil(timeoutMillis = 5_000) { data { planner.items.get(item)?.notes } == "" }
            await(hasTestTag(UiTags.TITLE_FIELD))
            data { planner.writer.history.clear() }
            tap(UiTags.BACK)
            // the "Undone" snackbar lies over the add button until it goes
            awaitGone(hasText(com.kyle.planner.ui.model.Messages.UNDONE))
            quickAdd("Second")
            ui.waitUntil(timeoutMillis = 5_000) {
                data {
                    planning.days
                        .day(THU)
                        .lines.size
                } == 2
            }
            tap(RowTags.row(id("Second")))
            awaitTag(UiTags.TITLE_FIELD)

            tap(UiTags.UNDO)

            awaitGone(hasTestTag(UiTags.TITLE_FIELD))
            assertEquals(listOf("Short lived"), titles())
            tap(UiTags.REDO)
            await(hasText("Second"))
            assertEquals(listOf("Short lived", "Second"), titles())
        }

    @Test
    fun aParentsFieldShowsTheStoredTitleAfterItsRenameWasUndoneFromASubtasksPage() =
        onPhone {
            quickAdd("Parent")
            val parent = id("Parent")
            tap(RowTags.row(parent))
            awaitTag(UiTags.TITLE_FIELD)
            type(UiTags.TITLE_FIELD, "Renamed")
            ui.mainClock.advanceTimeBy(1_000)
            ui.waitUntil(timeoutMillis = 5_000) { titles() == listOf("Renamed") }
            tap(UiTags.ADD_SUBTASK)
            type(UiTags.PROMPT_FIELD, "Child")
            tapText("Save")
            await(hasText("Child"))
            click(hasText("Child"))
            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Child"))

            tap(UiTags.UNDO) // the subtask: its page closes
            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Renamed"))
            tap(UiTags.UNDO) // the rename

            await(hasTestTag(UiTags.TITLE_FIELD) and hasText("Parent"))
            tap(UiTags.BACK)
            ui.waitForIdle()
            assertEquals(listOf("Parent"), titles())
        }

    @Test
    fun undoingTheProjectWhoseOwnPageIsOpenDoesNotBreakTheScreen() =
        onPhone {
            tap(UiTags.NAV_PLAN)
            awaitTag(UiTags.FAB)
            arrange { Commands.createProject(this, "Garden") }
            await(hasText("Garden"))
            tap(UiTags.UNDO)
            awaitGone(hasText("Garden"))
            tap(UiTags.REDO)
            await(hasText("Garden"))
        }

    /** The "Plan" title of the Plan tab stays on one line. */
    private fun planTitleLines(
        width: Int,
        scale: Float,
    ): Int {
        var lines = 0
        sized(width, 780, scale) {
            tap(UiTags.NAV_PLAN)
            val results = mutableListOf<TextLayoutResult>()
            ui
                .onAllNodes(hasText("Plan"), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .first { it.boundsInRoot.top < TOP_BAR }
                .config[SemanticsActions.GetTextLayoutResult]
                .action!!
                .invoke(results)
            lines = results.single().lineCount
        }
        return lines
    }

    @Test
    fun thePlanTitleStaysOnOneLine() {
        val wrapped =
            listOf(320, 360, 393, 411).flatMap { width ->
                listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f).mapNotNull { scale ->
                    val lines = planTitleLines(width, scale)
                    if (lines > 1) "${width}dp x$scale: $lines lines" else null
                }
            }
        println("PLAN TITLE wrapped: $wrapped")
        kotlin.test.assertEquals(emptyList<String>(), wrapped)
    }

    /** The List / Calendar switch of a phone on its side shows the whole word at large text. */
    @Test
    fun theCalendarSwitchLabelIsNotCutOnAPhoneOnItsSide() {
        val cut = mutableListOf<String>()
        for ((width, scale) in listOf(640 to 1.3f, 640 to 2f, 780 to 1.3f, 780 to 2f)) {
            sized(width, 360, scale) {
                tap(CalendarTags.MODE_CALENDAR)
                val results = mutableListOf<TextLayoutResult>()
                val node =
                    ui
                        .onAllNodes(hasText("Calendar"), useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .first { it.boundsInRoot.top < TOP_BAR }
                node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                val needs = results.single().multiParagraph.maxIntrinsicWidth
                if (needs > node.size.width + 0.5f) cut += "${width}dp x$scale: 'Calendar' needs $needs, has ${node.size.width}"
            }
        }
        println("MODE SWITCH cut: $cut")
        kotlin.test.assertEquals(emptyList<String>(), cut)
    }

    private companion object {
        const val TOP_BAR = 130f
    }
}
