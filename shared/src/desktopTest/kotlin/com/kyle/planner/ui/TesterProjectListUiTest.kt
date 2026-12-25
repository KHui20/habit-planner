@file:Suppress(
    "FunctionNaming",
    "MaxLineLength",
    "LongMethod",
    "LargeClass",
    "TooManyFunctions",
    "ForEachOnRange",
    "DestructuringDeclarationWithTooManyEntries",
)
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// ---------------------------------------------------------------- helpers ----------------------------------------------

private fun Phone.boundsTop(tag: String): Float =
    ui
        .onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode()
        .positionInRoot.y

private fun Phone.boundsBottom(tag: String): Float =
    ui.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }

private fun Phone.height(tag: String): Int =
    ui
        .onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode()
        .size.height

private fun Phone.drag(
    tag: String,
    dy: Float,
) {
    ui.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput {
        down(center)
        advanceEventTime(1_000)
        move()
        repeat(20) { moveBy(Offset(0f, dy / 20)) }
    }
    ui.waitForIdle()
    ui.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { up() }
    ui.waitForIdle()
}

private fun Phone.until(
    what: String,
    condition: () -> Boolean,
) {
    try {
        ui.waitUntil(what, 10_000) { condition() }
    } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError(what, timeout)
    }
}

private fun Phone.todayTitles(): List<String> =
    data {
        planning.days
            .day(THU)
            .timed
            .map { it.item.title }
    }

private fun Phone.checklist(): List<String> =
    data {
        planning.days
            .day(THU)
            .untimed
            .map { it.item.title }
    }

private fun Phone.projectOrder(): List<String> =
    data {
        planner.projects
            .observeAll()
            .first()
            .map { it.id }
    }

private fun Phone.project(
    id: String,
    key: String,
    name: String = id,
    vararg tasks: String,
) = data {
    planner.projects.create(Project(id, name, sortKey = key))
    tasks.forEachIndexed { i, t -> planner.items.create(Item(t, ItemKind.TASK, t, projectId = id, sortKey = "a$i")) }
}

private fun Phone.handle(id: String) = UiTags.projectHandle(id)

private fun Phone.count(tag: String) = ui.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

private const val ROUNDS = 300

private const val LONG_TITLE =
    "A very long title that certainly has to wrap over several lines on a narrow phone screen because it goes on and on and on " +
        "about the thing that is to be done and then some more words to make sure of it"

/**
 * Tester (T-018): the screens. Covers the shared drag code on Today (it changed for Plan), the Plan list limits, long
 * names, the project name in an item's path when things are deleted, and keeping one's place in the Plan list.
 */
class TesterProjectListUiTest {
    // ------------------------------------------------ Today's drag (shared Reorderable changed) ------------------------

    @Test
    fun todaysScheduleDragStillReordersRowsOfUnequalHeightRepeatedly() =
        onPhone {
            val titles = listOf("A short", "B $LONG_TITLE", "C short", "D short")
            val ids =
                data {
                    titles.mapIndexed { i, t ->
                        Commands
                            .quickAdd(
                                this,
                                QuickAddDraft(
                                    title = t,
                                    start = "0${8 + i / 2}:${if (i % 2 == 0) "00" else "30"}".takeLast(5),
                                    minutes = "30",
                                ),
                                THU,
                            ).id
                    }
                }
            val (a, b, c, d) = ids
            val (ta, tb, tc, td) = titles
            ids.forEach { awaitTag(RowTags.row(it)) }
            ui.waitForIdle()
            assertEquals(titles, todayTitles())
            assertTrue(height(RowTags.row(b)) > height(RowTags.row(a)) + 30, "the rows really are of unequal height")

            fun up(
                row: String,
                over: String,
            ) = drag(RowTags.handle(row), boundsTop(RowTags.row(over)) - boundsTop(RowTags.row(row)))

            fun down(
                row: String,
                under: String,
            ) = drag(RowTags.handle(row), boundsBottom(RowTags.row(under)) - boundsBottom(RowTags.row(row)))

            fun expect(vararg order: String) {
                until("order ${order.map { it.take(1) }}, is ${todayTitles().map { it.take(1) }}") { todayTitles() == order.toList() }
                until("rows laid out in that order") {
                    val tops = order.map { boundsTop(RowTags.row(ids[titles.indexOf(it)])) }
                    tops == tops.sorted()
                }
                ui.waitForIdle()
            }

            down(a, c) // short over tall and short
            expect(tb, tc, ta, td)
            up(d, b) // short over everything, after the order changed (heights must follow the item, not the position)
            expect(td, tb, tc, ta)
            down(b, a) // the tall one to the end
            expect(td, tc, ta, tb)
            up(b, c) // and back up
            expect(td, tb, tc, ta)
            // cascade: the day still starts at 08:00 and nothing overlaps
            val day = data { planning.days.day(THU) }
            assertEquals(
                "08:00",
                day.timed
                    .first()
                    .start
                    .toString(),
            )
            day.timed.zipWithNext().forEach { (x, y) ->
                assertEquals(x.start!!.toSecondOfDay() + x.minutes!! * 60, y.start!!.toSecondOfDay())
            }
        }

    @Test
    fun todaysChecklistDragAndATinyDragBehaveAsBefore() =
        onPhone {
            val ids = data { listOf("One", "Two $LONG_TITLE", "Three").map { Commands.quickAdd(this, QuickAddDraft(title = it), THU).id } }
            ids.forEach { awaitTag(RowTags.row(it)) }
            ui.waitForIdle()
            val start = checklist()

            val changes = data { planner.changes.all() }
            drag(RowTags.handle(ids[2]), -10f)
            assertEquals(changes, data { planner.changes.all() }, "a drag that passes nothing writes nothing")

            drag(RowTags.handle(ids[2]), boundsTop(RowTags.row(ids[0])) - boundsTop(RowTags.row(ids[2])))
            until("Three first: ${checklist()}") { checklist() == listOf(start[2], start[0], start[1]) }
            until("Three shown first") { boundsTop(RowTags.row(ids[2])) < boundsTop(RowTags.row(ids[0])) }
            ui.waitForIdle()
            drag(RowTags.handle(ids[2]), boundsBottom(RowTags.row(ids[1])) - boundsBottom(RowTags.row(ids[2])))
            until("back: ${checklist()}") { checklist() == start }
        }

    @Test
    fun todaysDragWorksOnAScrolledDayWithARunningTimer() =
        onPhone {
            val ids =
                data {
                    (10..27).map { i ->
                        Commands
                            .quickAdd(
                                this,
                                QuickAddDraft(title = "Row $i", start = "$i:00".takeIf { i < 24 } ?: "23:$i", minutes = "1"),
                                THU,
                            ).id
                    }
                }
            data { planning.days.startTimer(ids[0], THU) }
            awaitTag(RowTags.row(ids.last()))
            ui.onNodeWithTag(RowTags.handle(ids.last()), useUnmergedTree = true).performScrollTo()
            ui.waitForIdle()
            val before = todayTitles()
            val last = before.size - 1
            val rowOf = { title: String -> RowTags.row(id(title)) }

            tick(3_000)
            drag(RowTags.handle(id(before[last])), boundsTop(rowOf(before[last - 2])) - boundsTop(rowOf(before[last])))

            val expected = before.toMutableList().also { it.add(last - 2, it.removeAt(last)) }
            until("moved two places up: ${todayTitles()}") { todayTitles() == expected }
        }

    // ------------------------------------------------ Plan drag limits --------------------------------------------------

    @Test
    fun theInboxAndHabitsCannotBeDisplacedHoweverFarAProjectIsDragged() =
        onPhone {
            data {
                Commands.quickAdd(this, QuickAddDraft(title = "Loose", placeOnDay = false), THU)
                Commands.quickAdd(
                    this,
                    QuickAddDraft(title = "Stretch", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY)),
                    THU,
                )
            }
            project("p", "a", "Alpha", "Write")
            project("q", "b", "Beta", "Read")
            tap(UiTags.NAV_PLAN)
            awaitTag(handle("q"))
            awaitText("Habits")

            fun top(text: String) =
                ui
                    .onAllNodes(hasText(text), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .first()
                    .positionInRoot.y

            drag(handle("q"), -2_000f)
            until("q first") { projectOrder() == listOf("q", "p") }
            until("shown first") { boundsTop(handle("q")) < boundsTop(handle("p")) }
            assertTrue(top("Inbox") < top("Loose") && top("Loose") < boundsTop(handle("q")), "Inbox stays first")

            drag(handle("q"), 2_000f)
            until("q last") { projectOrder() == listOf("p", "q") }
            until("shown last") { boundsTop(handle("p")) < boundsTop(handle("q")) }
            assertTrue(boundsTop(handle("q")) < top("Habits") && top("Habits") < top("Stretch"), "Habits stays last")

            // dragging the only possible neighbour past the ends changes nothing
            val changes = data { planner.changes.all() }
            drag(handle("p"), -2_000f)
            drag(handle("q"), 2_000f)
            assertEquals(changes, data { planner.changes.all() })
        }

    @Test
    fun moveUpAndMoveDownAccessibilityActionsReorderAndAreNotOfferedPastTheEnds() =
        onPhone {
            project("p", "a", "Alpha")
            project("q", "b", "Beta")
            project("r", "c", "Gamma")
            tap(UiTags.NAV_PLAN)
            awaitTag(handle("r"))

            fun actions(id: String) =
                ui
                    .onNodeWithTag(handle(id))
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsActions.CustomActions)
                    .orEmpty()

            assertEquals(listOf("Move down"), actions("p").map { it.label })
            assertEquals(listOf("Move up", "Move down"), actions("q").map { it.label })
            assertEquals(listOf("Move up"), actions("r").map { it.label })
            actions("r").single().action()
            until("r second") { projectOrder() == listOf("p", "r", "q") }
            ui.waitForIdle()
            until("actions follow") { actions("r").size == 2 }
            actions("r").first { it.label == "Move up" }.action()
            until("r first") { projectOrder() == listOf("r", "p", "q") }
        }

    @Test
    fun draggingToTheTopEdgeScrollsUpAndTheLastProjectReachesTheFirstPlace() =
        onPhone {
            val ids = (10..29).map { "p$it" }
            ids.forEach { project(it, "k$it", "Name $it", "task $it") }
            tap(UiTags.NAV_PLAN)
            awaitTag(handle("p10"))
            ui.onNodeWithTag(handle("p29")).performScrollTo()
            ui.waitForIdle()

            drag(handle("p29"), 110f - boundsTop(handle("p29")))

            until("p29 first: ${projectOrder()}") { projectOrder() == listOf("p29") + ids.dropLast(1) }
        }

    // ------------------------------------------------ long names --------------------------------------------------------

    private fun longNameKeepsEverythingReachable(
        name: String,
        fontScale: Float,
    ) = onPhone(fontScale) {
        project("p", "a", name, "Write")
        tap(UiTags.NAV_PLAN)
        awaitTag(handle("p"))
        ui.onNodeWithTag(handle("p")).assertIsDisplayed()
        ui.onNodeWithTag(UiTags.projectArrow("p")).assertIsDisplayed()
        ui.onNodeWithTag(UiTags.projectMenu("p")).assertIsDisplayed()
        ui.onNodeWithTag(UiTags.option("add_task_p")).assertIsDisplayed()
        tap(UiTags.projectMenu("p"))
        tap(UiTags.option("Edit project…"))
        awaitTag(UiTags.SAVE)
        ui.onNodeWithTag(UiTags.SAVE).assertIsDisplayed()
        tapText("Cancel")
        tap(UiTags.projectMenu("p"))
        tap(UiTags.option("Delete project…"))
        val button = hasText("Delete") and hasAnyAncestor(isDialog())
        await(button)
        ui.onNode(button).assertIsDisplayed()
        click(button)
        until("deleted") { projectOrder().isEmpty() }
    }

    @Test
    fun aSixtyCharacterEmojiNameAtDoubleFontSizeKeepsEveryControl() =
        longNameKeepsEverythingReachable("🎯 Thesis — chapter four, the literature review and appendices", 2f)

    @Test
    fun aThreeHundredCharacterNameKeepsEveryControl() = longNameKeepsEverythingReachable("Long project name ".repeat(17).trim(), 1f)

    // ------------------------------------------------ the project name in an item's path (D43) --------------------------

    private fun Phone.research(): String {
        project("research", "m", "Research", "Paper", "Review")
        data { planning.backlog.addToDay("Paper", THU) }
        return "Paper"
    }

    private fun Phone.openFromToday(item: String) {
        await(hasTestTag(RowTags.row(item)))
        tap(RowTags.row(item))
        awaitTag(UiTags.crumb("research"))
    }

    private fun Phone.deleteOpenItem() {
        tap(UiTags.DETAIL_MENU)
        tap(UiTags.option("Delete…"))
        click(hasText("Delete") and hasAnyAncestor(isDialog()))
    }

    @Test
    fun deletingAnItemOpenedFromTheProjectViewGoesBackExactlyOnePage() =
        onPhone {
            val paper = research()
            openFromToday(paper)
            tap(UiTags.crumb("research"))
            awaitTag(handle("research"))
            tap(UiTags.node("Review"))
            awaitTag(UiTags.DETAIL_MENU)

            deleteOpenItem()

            awaitTag(handle("research"))
            ui.waitForIdle()
            Thread.sleep(500)
            ui.waitForIdle()
            assertEquals(1, count(handle("research")), "still the project view, not two pages back")
            assertEquals(0, count(UiTags.node("Review")))
            tap(UiTags.BACK)
            awaitTag(UiTags.crumb("research"))
        }

    @Test
    fun aProjectDeletedElsewhereUnderAWholeStackLeavesNoEmptyPage() =
        onPhone {
            val paper = research()
            openFromToday(paper)
            tap(UiTags.crumb("research"))
            awaitTag(handle("research"))
            tap(UiTags.node("Review"))
            awaitTag(UiTags.crumb("research"))

            data { planner.projects.delete("research") }

            // the item page on top leaves: the project view without the project
            awaitText("No unscheduled tasks")
            awaitGone(hasTestTag(UiTags.DETAIL_MENU))
            assertEquals(0, count(handle("research")))
            tap(UiTags.BACK)
            // the item page below was deleted too and leaves by itself: Today
            awaitTag(UiTags.FAB)
            awaitGone(hasTestTag(UiTags.BACK))
            awaitTag(UiTags.FIRST_HINT)
        }

    @Test
    fun anItemLeftBehindByADeletedProjectHasNoProjectInItsPathAndSitsInTheInbox() =
        onPhone {
            project("research", "m", "Research")
            data {
                planner.projects.delete("research")
                // what a merge can produce: a task added on another device while the project was deleted here
                planner.items.create(Item("late", ItemKind.TASK, "Late", projectId = "research", sortKey = "a"))
                planner.items.create(Item("unscheduled", ItemKind.TASK, "Unscheduled", projectId = "research", sortKey = "b"))
                planning.backlog.addToDay("late", THU)
            }
            awaitTag(RowTags.row("late"))
            tap(RowTags.row("late"))
            awaitTag(UiTags.TITLE_FIELD)
            assertEquals(0, count(UiTags.crumb("research")))
            tap(UiTags.BACK)
            tap(UiTags.NAV_PLAN)
            awaitTag(UiTags.node("unscheduled"))
        }

    @Test
    fun theSubtaskPathAlsoOpensTheProjectAndBackRetracesEveryStep() =
        onPhone {
            val paper = research()
            val sub = data { Commands.addSubtask(this, planner.items.get(paper)!!, "Outline") }
            openFromToday(paper)
            click(hasText("Outline"))
            awaitTag(UiTags.crumb(paper))
            tap(UiTags.crumb("research"))
            awaitTag(handle("research"))
            tap(UiTags.BACK)
            awaitTag(UiTags.crumb(paper))
            assertTrue(exists(hasTestTag(UiTags.TITLE_FIELD) and hasText(sub.title)))
            tap(UiTags.BACK)
            await(hasText("Outline"))
            assertEquals(0, count(UiTags.crumb(paper)))
            tap(UiTags.BACK)
            await(hasTestTag(RowTags.row(paper)))
            assertEquals(0, count(UiTags.BACK))
        }

    @Test
    fun aHabitsPathOpensItsProject() =
        onPhone {
            project("research", "m", "Research")
            val habit =
                data {
                    Commands.quickAdd(
                        this,
                        QuickAddDraft(
                            title = "Read daily",
                            kind = ItemKind.HABIT,
                            projectId = "research",
                            repeat = RepeatDraft(RepeatKind.DAILY),
                        ),
                        THU,
                    )
                }
            openFromToday(habit.id)
            tap(UiTags.crumb("research"))
            awaitTag(handle("research"))
            tap(UiTags.BACK)
            awaitTag(UiTags.crumb("research"))
        }

    // Failed in T-018 round 1: the page's "leave if gone" effect compared the loaded page with a stale detail value, so a
    // first load that arrived before the effect ran closed the page of a live item. A race, hence the many rounds.
    @Test
    fun openingAnItemPageManyTimesNeverClosesItByItself() =
        onPhone {
            val paper = research()
            await(hasTestTag(RowTags.row(paper)))
            for (round in 1..ROUNDS) {
                tap(RowTags.row(paper))
                until("round $round: neither the page nor Today") { count(UiTags.crumb("research")) > 0 || count(UiTags.BACK) == 0 }
                ui.waitForIdle()
                assertEquals(1, count(UiTags.BACK), "round $round: the page of a live item closed by itself")
                tap(UiTags.BACK)
                await(hasTestTag(RowTags.row(paper)))
            }
        }

    // ------------------------------------------------ round 2: adding into a folded project ------------------------------

    private fun Phone.folded(): Set<String> = data { devicePrefs.hiddenProjects }

    private fun Phone.twoFoldedProjects() {
        project("p", "a", "Alpha", "Write")
        project("q", "b", "Beta", "Read")
        data { devicePrefs.hiddenProjects = setOf("p", "q") }
        tap(UiTags.NAV_PLAN)
        awaitTag(handle("q"))
    }

    /** A chip of the New task dialog; the project chips come before the priority ones, which also have a "None". */
    private fun Phone.chip(name: String) {
        val chip = hasText(name) and isSelectable() and hasAnyAncestor(isDialog())
        until("chip $name") { ui.onAllNodes(chip).fetchSemanticsNodes().isNotEmpty() }
        ui.onAllNodes(chip).onFirst().performScrollTo()
        ui.onAllNodes(chip).onFirst().performClick()
        ui.waitForIdle()
    }

    @Test
    fun theInboxAddButtonUnfoldsOnlyTheProjectPickedInTheDialog() =
        onPhone {
            twoFoldedProjects()
            tap(UiTags.option("add_task_inbox"))
            assertEquals(setOf("p", "q"), folded(), "opening the Inbox dialog unfolds nothing")
            type(UiTags.TITLE_FIELD, "Outline")
            chip("Beta")
            assertEquals(setOf("p", "q"), folded(), "picking is not adding")
            tap(UiTags.SAVE)
            await(hasText("Outline"))
            assertEquals(setOf("p"), folded())
            assertTrue(exists(hasText("Read")))
            assertTrue(!exists(hasText("Write")))
        }

    @Test
    fun aCancelledNewTaskDialogOrAChoiceTakenBackUnfoldsNothing() =
        onPhone {
            twoFoldedProjects()
            val changes = data { planner.changes.all() }
            tap(UiTags.FAB)
            type(UiTags.TITLE_FIELD, "Never")
            chip("Alpha")
            tapText("Cancel")
            awaitGone(hasTestTag(UiTags.TITLE_FIELD))
            assertEquals(setOf("p", "q"), folded())
            assertEquals(changes, data { planner.changes.all() })

            // a project picked and then taken back: the task goes to the Inbox
            tap(UiTags.FAB)
            type(UiTags.TITLE_FIELD, "Loose")
            chip("Alpha")
            chip("None")
            tap(UiTags.SAVE)
            await(hasText("Loose"))
            assertEquals(setOf("p", "q"), folded())
        }

    @Test
    fun aSubtaskAddedFromTheItemPageLeavesTheFoldedProjectsAsTheyAre() =
        onPhone {
            val paper = research()
            project("q", "z", "Beta", "Read")
            data { devicePrefs.hiddenProjects = setOf("research", "q") }
            openFromToday(paper)
            tap("add_subtask")
            type(UiTags.PROMPT_FIELD, "Figures")
            tap(UiTags.SAVE)
            // it shows where it was added
            await(hasText("Figures"))
            assertEquals(setOf("research", "q"), folded())
        }

    // ------------------------------------------------ round 2: the page still leaves when its item is gone --------------

    @Test
    fun aPageWhoseItemIsDeletedElsewhereAlwaysLeavesEvenWhileStillLoading() =
        onPhone {
            val ids = data { (1..40).map { Commands.quickAdd(this, QuickAddDraft(title = "Gone $it"), THU).id } }
            ids.forEachIndexed { i, id ->
                await(hasTestTag(RowTags.row(id)))
                val row = ui.onNodeWithTag(RowTags.row(id))
                runCatching { row.performScrollTo() }
                row.performClick()
                // half the time before the page has loaded, half the time after
                if (i % 2 == 0) await(hasTestTag(UiTags.TITLE_FIELD))
                data { planner.items.delete(id) }
                awaitGone(hasTestTag(UiTags.BACK))
                awaitGone(hasTestTag(RowTags.row(id)))
            }
        }

    @Test
    fun aDeletedSubtaskPageLeavesAndItsParentPageStays() =
        onPhone {
            val paper = research()
            val sub = data { Commands.addSubtask(this, planner.items.get(paper)!!, "Outline") }
            openFromToday(paper)
            click(hasText("Outline"))
            awaitTag(UiTags.crumb(paper))

            data { planner.items.delete(sub.id) }

            awaitGone(hasTestTag(UiTags.crumb(paper)))
            awaitTag(UiTags.crumb("research"))
            ui.waitForIdle()
            assertEquals(1, count(UiTags.BACK), "one page back, not two")
            assertTrue(exists(hasTestTag(UiTags.TITLE_FIELD) and hasText(paper)))
        }

    // ------------------------------------------------ keeping one's place (LazyColumn was replaced) ---------------------

    @Test
    fun thePlanListKeepsItsPlaceAndOpenSubtasksOverAnItemPageAndATabSwitch() =
        onPhone {
            (10..29).forEach { project("p$it", "k$it", "Name $it", "task$it") }
            data { Commands.addSubtask(this, planner.items.get("task29")!!, "Deep one") }
            tap(UiTags.NAV_PLAN)
            awaitTag(handle("p10"))
            tap(UiTags.toggle("task29"))
            await(hasText("Deep one"))
            ui.onNodeWithTag(UiTags.node("task29")).performScrollTo()
            ui.waitForIdle()
            val place = boundsTop(handle("p29"))
            assertTrue(place in 0f..900f)

            fun samePlace(after: String) {
                awaitTag(handle("p29"))
                ui.waitForIdle()
                until("$after: at $place, is ${boundsTop(handle("p29"))}") { boundsTop(handle("p29")) == place }
                assertTrue(exists(hasText("Deep one")), "$after: the subtask stays unfolded")
            }

            tap(UiTags.node("task29"))
            awaitTag(UiTags.TITLE_FIELD)
            tap(UiTags.BACK)
            samePlace("back from an item")

            tap(UiTags.NAV_STATS)
            tap(UiTags.NAV_PLAN)
            samePlace("back from another tab")

            // open the project view from that item and leave it by the bottom bar: the tab is where it was
            tap(UiTags.node("task29"))
            tap(UiTags.crumb("p29"))
            awaitTag(UiTags.BACK)
            tap(UiTags.NAV_PLAN)
            awaitGone(hasTestTag(UiTags.BACK))
            samePlace("bottom bar from the project view")
        }

    @Test
    fun thePlanListAndTheProjectViewSurviveBeingRecreatedByTheSystem() =
        runDesktopComposeUiTest(width = 420, height = 900) {
            val db = TestPlanner("d")
            val env = AppEnv(db.planner, { TimeZone.UTC })
            runBlocking {
                (10..29).forEach {
                    env.planner.projects.create(Project("p$it", "Name $it", sortKey = "k$it"))
                    env.planner.items.create(Item("task$it", ItemKind.TASK, "task$it", projectId = "p$it", sortKey = "a"))
                }
            }
            // what the system does: save every saveable value, throw the screen away, build it again from those values
            var registry by mutableStateOf(SaveableStateRegistry(null) { true })
            var shown by mutableStateOf(true)
            setContent {
                // an if, not key(n): the composite keys the values are saved under must be the same afterwards
                if (shown) {
                    CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { App(darkTheme = false) { env } }
                }
            }

            fun recreate() {
                waitForIdle()
                val saved = runOnUiThread { registry.performSave() }
                check(saved.isNotEmpty()) { "nothing was saved" }
                runOnUiThread { shown = false }
                waitForIdle()
                runOnUiThread {
                    registry = SaveableStateRegistry(saved) { true }
                    shown = true
                }
                waitForIdle()
            }

            fun await(tag: String) = waitUntil("shown $tag", 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

            fun top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

            fun tap(tag: String) {
                await(tag)
                val node = onNodeWithTag(tag)
                runCatching { node.performScrollTo() }
                node.performTouchInput {
                    down(center)
                    up()
                }
                waitForIdle()
            }

            tap(UiTags.NAV_PLAN)
            await(UiTags.node("task25"))
            onNodeWithTag(UiTags.node("task25")).performScrollTo()
            waitForIdle()
            val place = top(UiTags.projectHandle("p25"))

            recreate()
            await(UiTags.projectHandle("p25"))
            waitForIdle()
            assertEquals(place, top(UiTags.projectHandle("p25")), "the Plan tab keeps its place")

            tap(UiTags.node("task25"))
            tap(UiTags.crumb("p25"))
            await(UiTags.BACK)
            await(UiTags.projectHandle("p25"))
            waitForIdle()
            onNodeWithTag(UiTags.node("task15")).performScrollTo()
            waitForIdle()
            val there = top(UiTags.node("task15"))

            recreate()
            await(UiTags.node("task15"))
            waitForIdle()
            assertEquals(there, top(UiTags.node("task15")), "the project view keeps the user's own place, not the project's")
            tap(UiTags.BACK)
            await(UiTags.crumb("p25"))
            tap(UiTags.BACK)
            await(UiTags.projectHandle("p25"))
            waitForIdle()
            assertEquals(place, top(UiTags.projectHandle("p25")))
            db.driver.close()
        }

    @Test
    fun cancellingTheDeleteWritesNothingAndTheCountNamesHabits() =
        onPhone {
            val paper = research()
            data {
                Commands.quickAdd(
                    this,
                    QuickAddDraft(title = "Daily", kind = ItemKind.HABIT, projectId = "research", repeat = RepeatDraft(RepeatKind.DAILY)),
                    THU,
                )
                planning.days.startTimer(paper, THU)
                planning.timeLog.logTime(paper, THU, 42)
            }
            tap(UiTags.NAV_PLAN)
            val changes = data { planner.changes.all() }
            tap(UiTags.projectMenu("research"))
            tap(UiTags.option("Delete project…"))
            await(hasText("It has 2 tasks and 1 habit", substring = true))
            tapText("Cancel")
            assertEquals(changes, data { planner.changes.all() })
            assertTrue(
                data {
                    planning.days
                        .day(THU)
                        .lines
                        .any { it.timer.runningEntryId != null }
                },
                "the timer still runs",
            )

            tap(UiTags.projectMenu("research"))
            tap(UiTags.option("Delete project…"))
            click(hasText("Delete") and hasAnyAncestor(isDialog()))
            until("gone") { projectOrder().isEmpty() }
            assertNull(data { planner.items.get(paper) })
            tap(UiTags.NAV_TODAY)
            awaitTag(UiTags.FIRST_HINT)
            tap(UiTags.NAV_STATS)
            // Stats names a deleted item from the day of its deletion (T-022 round 2, D57)
            awaitText("Paper")
            awaitText("42 min")
            assertTrue(ui.onAllNodes(hasText("Deleted item", substring = true)).fetchSemanticsNodes().isEmpty())
        }
}
