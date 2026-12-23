@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.FileDevicePrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val WAIT_MS = 15_000L
private const val LONG_PRESS_MS = 1_000L

/** A project header closer to the top than this is the first thing below the Plan top bar. */
private const val TOP_OF_LIST = 130f

/** The real [App] on a database and a device-preferences file that both survive [restart]. */
private class ProjectPhone(
    val ui: ComposeUiTest,
) {
    private val folder = Files.createTempDirectory("projects")
    private val ids = AtomicInteger()
    private val drivers = mutableListOf<app.cash.sqldelight.db.SqlDriver>()
    private var session by mutableStateOf(0)
    var env = open()
        private set

    private fun open(): AppEnv {
        val driver = JvmDriverFactory(folder.resolve("planner.db")).create().also { drivers += it }
        val planner = Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "p-${ids.incrementAndGet()}" })
        return AppEnv(planner, { TimeZone.UTC }, FileDevicePrefs(folder.resolve(FileDevicePrefs.FILE_NAME)))
    }

    fun start() {
        ui.setContent { key(session) { App(darkTheme = false) { env } } }
    }

    fun restart() {
        ui.waitForIdle()
        env = open()
        session++
        ui.waitForIdle()
    }

    fun close() = drivers.forEach { it.close() }

    fun <T> data(block: suspend AppEnv.() -> T): T = runBlocking { env.block() }

    /** Creates a project with the given root tasks (ids are the names in lower case). */
    fun project(
        name: String,
        sortKey: String,
        vararg tasks: String,
    ) = data {
        val id = name.lowercase()
        planner.projects.create(Project(id, name, sortKey = sortKey))
        tasks.forEachIndexed { i, title ->
            planner.items.create(Item(title.lowercase(), ItemKind.TASK, title, projectId = id, sortKey = "a$i"))
        }
    }

    /** Enough projects before (sort keys "a..") that a later one starts below the screen. */
    fun projectsAbove() {
        for (i in 1..12) project("Filler%02d".format(i), "a%02d".format(i), "Filler task $i")
    }

    /** A tall project at the end, so that the list can scroll the one before it up to the top. */
    fun projectBelow() {
        project("Zeta", "z")
        data {
            for (i in 10..21) planner.items.create(Item("zeta$i", ItemKind.TASK, "Zeta task $i", projectId = "zeta", sortKey = "a$i"))
        }
    }

    fun order(): List<String> =
        data {
            planner.projects
                .observeAll()
                .first()
                .map { it.name }
        }

    fun count(matcher: SemanticsMatcher) = ui.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size

    fun await(matcher: SemanticsMatcher) = ui.waitUntil("shown: ${matcher.description}", WAIT_MS) { count(matcher) > 0 }

    fun awaitGone(matcher: SemanticsMatcher) = ui.waitUntil("gone: ${matcher.description}", WAIT_MS) { count(matcher) == 0 }

    fun until(
        what: String,
        condition: () -> Boolean,
    ) = ui.waitUntil(what, WAIT_MS) { condition() }

    fun tap(tag: String) {
        await(hasTestTag(tag))
        val node = ui.onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        ui.waitForIdle()
    }

    fun openPlan() = tap(UiTags.NAV_PLAN)

    fun menu(
        projectId: String,
        entry: String,
    ) {
        tap(UiTags.projectMenu(projectId))
        tap(UiTags.option(entry))
    }

    /** The y position of each project header's handle, top to bottom. */
    fun handleTop(projectId: String): Float =
        ui
            .onNodeWithTag(UiTags.projectHandle(projectId))
            .fetchSemanticsNode()
            .positionInRoot.y

    /** Waits until the project's header is the first thing under the Plan top bar. */
    fun awaitAtTop(projectId: String) {
        await(hasTestTag(UiTags.projectHandle(projectId)))
        until("$projectId at the top") { handleTop(projectId) < TOP_OF_LIST }
    }

    /** Long press on the project's handle and drag it [dy] pixels (screen density is 1), hold, then let go. */
    fun drag(
        projectId: String,
        dy: Float,
    ) {
        ui.onNodeWithTag(UiTags.projectHandle(projectId)).performTouchInput {
            down(center)
            advanceEventTime(LONG_PRESS_MS)
            move()
            repeat(10) { moveBy(Offset(0f, dy / 10)) }
        }
        // a list that scrolls under a held finger does so between these two
        ui.waitForIdle()
        ui.onNodeWithTag(UiTags.projectHandle(projectId)).performTouchInput { up() }
        ui.waitForIdle()
    }
}

private fun projectTest(body: ProjectPhone.() -> Unit) =
    runDesktopComposeUiTest(width = 420, height = 900) {
        val phone = ProjectPhone(this)
        try {
            phone.body()
        } finally {
            phone.close()
        }
    }

/** T-018 on the real screens: arrow, rename and colour, delete confirmation, drag reorder. */
class ProjectListUiTest {
    @Test
    fun theArrowHidesAndShowsTheTasksAndStaysSoAfterARestartWithoutBeingAChange() =
        projectTest {
            project("Alpha", "a", "Write")
            project("Beta", "b", "Read")
            start()
            openPlan()
            await(hasText("Write"))
            await(hasContentDescription("Hide tasks of Alpha"))
            val changes = data { planner.changes.all() }

            tap(UiTags.projectArrow("alpha"))

            await(hasContentDescription("Show tasks of Alpha"))
            awaitGone(hasText("Write"))
            assertEquals(1, count(hasText("Read")), "only that project folds")
            assertEquals(changes, data { planner.changes.all() }, "a device preference, not a change")

            restart()
            openPlan()
            await(hasContentDescription("Show tasks of Alpha"))
            assertEquals(0, count(hasText("Write")))

            tap(UiTags.projectArrow("alpha"))
            await(hasText("Write"))
        }

    @Test
    fun addingATaskToAFoldedProjectUnfoldsIt() =
        projectTest {
            project("Alpha", "a", "Write")
            start()
            openPlan()
            tap(UiTags.projectArrow("alpha"))
            awaitGone(hasText("Write"))

            tap(UiTags.option("add_task_alpha"))

            await(hasText("Write"))
            assertEquals(emptySet(), env.devicePrefs.hiddenProjects)
        }

    @Test
    fun editRenamesAndRecoloursAndShowsAfterARestart() =
        projectTest {
            project("Alpha", "a", "Write")
            start()
            openPlan()
            menu("alpha", "Edit project…")
            await(hasTestTag(UiTags.PROMPT_FIELD))
            ui.onNodeWithTag(UiTags.projectColor("None")).assertIsSelected()
            ui.onNodeWithTag(UiTags.PROMPT_FIELD).performTextClearance()
            ui.onNodeWithTag(UiTags.SAVE).assertIsNotEnabled()
            ui.onNodeWithTag(UiTags.PROMPT_FIELD).performTextInput("Thesis")
            tap(UiTags.projectColor("Blue"))
            tap(UiTags.SAVE)

            await(hasText("Thesis"))
            val saved = data { planner.projects.get("alpha") }
            assertEquals("Thesis" to 0xFF1565C0, saved?.name to saved?.color)

            restart()
            openPlan()
            await(hasText("Thesis"))
            menu("alpha", "Edit project…")
            await(hasTestTag(UiTags.PROMPT_FIELD))
            ui.onNodeWithTag(UiTags.projectColor("Blue")).assertIsSelected()
        }

    @Test
    fun editShowsAndSavesTheProjectNotes() =
        projectTest {
            project("Alpha", "a", "Write")
            start()
            openPlan()
            menu("alpha", "Edit project…")
            await(hasTestTag(UiTags.PROJECT_NOTES))
            ui.onNodeWithTag(UiTags.PROJECT_NOTES).performTextInput("Ward round first")
            tap(UiTags.SAVE)

            until("the notes are saved") { data { planner.projects.get("alpha") }?.notes == "Ward round first" }
            restart()
            openPlan()
            menu("alpha", "Edit project…")
            await(hasText("Ward round first"))

            ui.onNodeWithTag(UiTags.PROJECT_NOTES).performTextClearance()
            tap(UiTags.SAVE)
            until("the notes are cleared") { data { planner.projects.get("alpha") }?.notes == "" }
        }

    @Test
    fun deleteAsksWithTheTaskCountAndRemovesTheProjectFromPlanAndToday() =
        projectTest {
            project("Alpha", "a", "Write", "Print")
            project("Beta", "b", "Read")
            data {
                val write =
                    planner.items
                        .get("write")
                        ?: error("no task")
                Commands.addSubtask(this, write, "Outline")
                planning.backlog.addToDay("print", THU)
            }
            start()
            await(hasTestTag(RowTags.row("print")))
            openPlan()
            menu("alpha", "Delete project…")
            await(hasText("It has 3 tasks (subtasks, scheduled and done ones included)", substring = true))
            tapButton("Cancel")
            assertTrue(data { planner.projects.get("alpha") } != null)

            menu("alpha", "Delete project…")
            tapButton("Delete")

            awaitGone(hasText("Alpha"))
            assertEquals(0, count(hasText("Write")))
            assertEquals(1, count(hasText("Read")))
            assertNull(data { planner.items.get("print") })
            tap(UiTags.NAV_TODAY)
            awaitGone(hasTestTag(RowTags.row("print")))
        }

    private fun ProjectPhone.tapButton(text: String) {
        await(hasText(text))
        ui.onAllNodes(hasText(text))[0].performClick()
        ui.waitForIdle()
    }

    @Test
    fun theProjectNameInAnItemsPathOpensPlanThereUnfoldedAndBackReturnsToTheItem() =
        projectTest {
            projectsAbove()
            project("Research", "m", "Paper")
            projectBelow()
            data {
                planning.backlog.addToDay("paper", THU)
                devicePrefs.hiddenProjects = setOf("research", "filler01")
            }
            start()
            await(hasTestTag(RowTags.row("paper")))
            tap(RowTags.row("paper"))

            tap(UiTags.crumb("research"))

            await(hasTestTag(UiTags.projectHandle("research")))
            assertEquals(setOf("filler01"), env.devicePrefs.hiddenProjects, "only the project asked for is unfolded")
            // scrolled: the project is the first thing under the top bar
            awaitAtTop("research")
            assertTrue(handleTop("research") > 0f)
            assertEquals(1, count(hasTestTag(UiTags.NAV_PLAN)), "it is the Plan tab, with its bottom bar")

            tap(UiTags.BACK)
            await(hasTestTag(UiTags.crumb("research")))
            assertEquals(0, count(hasTestTag(UiTags.projectHandle("research"))))
            tap(UiTags.BACK)
            await(hasTestTag(RowTags.row("paper")))
        }

    @Test
    fun fromThatPlanViewAnItemOpensOnTopAndABottomTabLeavesTheStack() =
        projectTest {
            projectsAbove()
            project("Research", "m", "Paper", "Review")
            projectBelow()
            data { planning.backlog.addToDay("paper", THU) }
            start()
            await(hasTestTag(RowTags.row("paper")))
            tap(RowTags.row("paper"))
            tap(UiTags.crumb("research"))
            awaitAtTop("research")
            val place = handleTop("research")

            tap(UiTags.node("review"))
            await(hasTestTag(UiTags.crumb("research")))
            tap(UiTags.BACK)
            await(hasTestTag(UiTags.projectHandle("research")))
            ui.waitForIdle()
            assertEquals(place, handleTop("research"), "the place in the list is kept")

            tap(UiTags.NAV_TODAY)
            await(hasTestTag(RowTags.row("paper")))
            assertEquals(0, count(hasTestTag(UiTags.BACK)))
            // a second visit scrolls to the project again
            tap(RowTags.row("paper"))
            tap(UiTags.crumb("research"))
            awaitAtTop("research")
        }

    @Test
    fun deletingTheProjectFromThatViewLeavesNoPageForTheDeletedItem() =
        projectTest {
            project("Research", "m", "Paper")
            data { planning.backlog.addToDay("paper", THU) }
            start()
            await(hasTestTag(RowTags.row("paper")))
            tap(RowTags.row("paper"))
            tap(UiTags.crumb("research"))
            await(hasTestTag(UiTags.projectHandle("research")))
            menu("research", "Delete project…")
            tapButton("Delete")
            awaitGone(hasTestTag(UiTags.projectHandle("research")))

            tap(UiTags.BACK)

            awaitGone(hasTestTag(UiTags.BACK))
            assertEquals(1, count(hasTestTag(UiTags.NAV_TODAY)), "back on Today, not on an empty item page")
        }

    @Test
    fun thePageStackWithAProjectPageSurvivesRecreation() {
        val stack = listOf(DetailRef("a", THU), ProjectRef("p"), DetailRef("b", uiDay(1)))
        val text = with(DetailStackSaver) { SaverScope { true }.save(stack) }
        assertEquals("a|2026-12-24;p|project;b|2026-12-25", text)
        assertEquals(stack, DetailStackSaver.restore(text.orEmpty()))
    }

    @Test
    fun aTaskAddedFromNewTaskUnfoldsThePickedProjectSoThatItShows() =
        projectTest {
            project("Alpha", "a", "Write")
            project("Beta", "b", "Read")
            data { devicePrefs.hiddenProjects = setOf("alpha", "beta") }
            start()
            openPlan()
            await(hasContentDescription("Show tasks of Beta"))

            // no project picked: the task goes to the Inbox and nothing is unfolded
            tap(UiTags.FAB)
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextInput("Loose end")
            tap(UiTags.SAVE)
            await(hasText("Loose end"))
            assertEquals(setOf("alpha", "beta"), env.devicePrefs.hiddenProjects)

            tap(UiTags.FAB)
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextInput("Draft")
            // the chip is read from the merged tree: its text and its selection are two nodes underneath
            until("the project chips") { ui.onAllNodes(hasText("Beta") and isSelectable()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(hasText("Beta") and isSelectable()).performScrollTo().performClick()
            tap(UiTags.SAVE)

            await(hasText("Draft"))
            assertEquals(1, count(hasText("Read")), "the whole list of the picked project is shown")
            assertEquals(setOf("alpha"), env.devicePrefs.hiddenProjects)
            assertEquals(0, count(hasText("Write")))
        }

    @Test
    fun draggingAProjectReordersItAndTheOrderStaysAfterARestart() =
        projectTest {
            project("Alpha", "a", "Write")
            project("Beta", "b", "Read")
            project("Gamma", "c", "Sing")
            start()
            openPlan()
            await(hasText("Sing"))

            // the third project above the first
            drag("gamma", handleTop("alpha") - handleTop("gamma"))
            until("Gamma first") { order() == listOf("Gamma", "Alpha", "Beta") }
            until("shown first") { handleTop("gamma") < handleTop("alpha") }

            // and the first one down by one place
            drag("gamma", handleTop("alpha") - handleTop("gamma"))
            until("Gamma second") { order() == listOf("Alpha", "Gamma", "Beta") }

            restart()
            openPlan()
            await(hasText("Sing"))
            assertTrue(handleTop("alpha") < handleTop("gamma") && handleTop("gamma") < handleTop("beta"))
        }

    @Test
    fun aShortDragThatPassesNoNeighbourChangesNothing() =
        projectTest {
            project("Alpha", "a", "Write")
            project("Beta", "b", "Read")
            start()
            openPlan()
            await(hasText("Read"))
            val changes = data { planner.changes.all() }

            drag("beta", -20f)

            assertEquals(listOf("Alpha", "Beta"), order())
            assertEquals(changes, data { planner.changes.all() })
        }

    @Test
    fun draggingToTheBottomEdgeScrollsAndReachesAProjectBelowTheScreen() =
        projectTest {
            val names = (1..20).map { "Project%02d".format(it) }
            names.forEachIndexed { i, name -> project(name, "k%02d".format(i), "Task of $name") }
            start()
            openPlan()
            await(hasText("Project01"))
            val first = "project01"
            val screenBottom = 900f

            // to the bottom edge of the screen, far short of the last project's place in the list
            drag(first, screenBottom - 100f - handleTop(first))

            until("moved to the end") { order() == names.drop(1) + names.first() }
        }
}
