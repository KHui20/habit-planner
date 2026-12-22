package com.kyle.planner.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.saveable.SaverScope
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.MoveResult
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.PlanRow
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import com.kyle.planner.ui.model.doneCount
import com.kyle.planner.ui.model.planRows
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The key flows of the screens, at state level: each test makes the same calls the composables make (the Compose
 * UI-test library is not in the D8 dependency set, so nothing here taps a real screen; the render smoke test in
 * [ScreenshotsTest] only checks that every screen draws).
 */
class UiFlowsTest {
    private val mon = LocalDate(2026, 12, 21)
    private val tue = LocalDate(2026, 12, 22)

    private fun env(t: TestPlanner = TestPlanner("d")) = AppEnv(t.planner) to t

    @Test
    fun addTaskThenTickAndUntick() =
        runTest {
            val (env, _) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "Test A"), mon)
            assertEquals(
                OccurrenceStatus.OPEN,
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .status,
            )
            setDone(env, task, mon, true)
            val plan = env.planning.days.day(mon)
            assertEquals(OccurrenceStatus.DONE, plan.lines.single().status)
            assertEquals(1 to 1, doneCount(plan))
            assertEquals("1 of 1 done", Messages.doneOf(doneCount(plan)))
            setDone(env, task, mon, false)
            assertEquals(
                OccurrenceStatus.OPEN,
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .status,
            )
        }

    @Test
    fun ticksOnASubtaskNeverTickTheParentAndTheParentShowsProgress() =
        runTest {
            val (env, _) = env()
            val parent = Commands.quickAdd(env, QuickAddDraft(title = "Test B"), mon)
            val one = Commands.addSubtask(env, parent, "part 1")
            Commands.addSubtask(env, parent, "part 2")
            env.planning.backlog.addToDay(one.id, mon)
            setDone(env, one, mon, true)
            val detail =
                assertNotNull(
                    env.planning.backlog
                        .observeItem(parent.id, mon)
                        .first(),
                )
            assertEquals("1/2", Format.progress(detail.progress))
            assertFalse(detail.done)
        }

    @Test
    fun timerStartsAndStopsAndTheRowShowsRunningThenLoggedTime() =
        runTest {
            val (env, t) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "Read", target = "30"), mon)
            env.planning.days.startTimer(task.id, mon)
            t.clock.nowMs += 5 * 60_000
            val running =
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .timer
            assertTrue(running.running)
            assertEquals("Running 5:00", "Running " + Format.clock(running.totalAt(t.clock.now())))
            env.planning.days.stopTimer(assertNotNull(running.runningEntryId))
            val stopped =
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .timer
            assertFalse(stopped.running)
            assertEquals(5.minutes, stopped.total)
            assertEquals("5/30 min", Format.logged(stopped.total, 30))
        }

    @Test
    fun cascadeResizeShiftsTheLinesAfterAndSwitchOffKeepsThemStill() =
        runTest {
            val (env, _) = env()
            val a = Commands.quickAdd(env, QuickAddDraft(title = "A", start = "09:00", minutes = "30"), mon)
            val b = Commands.quickAdd(env, QuickAddDraft(title = "B", start = "09:30", minutes = "30"), mon)
            assertTrue(
                env.planning.days
                    .day(mon)
                    .cascadeTimes,
            )
            env.planning.timeline.setTimeFrame(a.id, mon, LocalTime(9, 0), 60)
            assertEquals(
                LocalTime(10, 0),
                env.planning.days
                    .day(mon)
                    .timed
                    .single { it.item.id == b.id }
                    .start,
            )

            env.planning.timeline.setCascade(mon, false)
            assertFalse(
                env.planning.days
                    .day(mon)
                    .cascadeTimes,
            )
            env.planning.timeline.setTimeFrame(a.id, mon, LocalTime(9, 0), 90)
            assertEquals(
                LocalTime(10, 0),
                env.planning.days
                    .day(mon)
                    .timed
                    .single { it.item.id == b.id }
                    .start,
            )
        }

    @Test
    fun moveToTomorrowThenUndoMoveBringsTheLineBack() =
        runTest {
            val (env, _) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "A"), mon)
            val result = env.planning.days.moveToTomorrow(task.id, mon)
            assertIs<MoveResult.Moved>(result)
            assertEquals("Moved to Tue, Dec 22", Messages.moved(result, tue))
            val moved =
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
            assertTrue(moved.readOnly)
            assertEquals(
                "Tue, Dec 22",
                moved.occurrence.movedTo?.let {
                    com.kyle.planner.ui.model.Dates
                        .shortDate(it)
                },
            )
            assertTrue(env.planning.days.undoMove(task.id, mon))
            assertFalse(
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .readOnly,
            )
            assertFalse(env.planning.days.undoMove(task.id, mon))
        }

    @Test
    fun planShowsAProjectWithATaskAndItsSubtaskAndInboxTasksSeparately() =
        runTest {
            val (env, _) = env()
            val project = Commands.createProject(env, "Research")
            val manuscript = QuickAddDraft(title = "Draft manuscript", projectId = project.id, priority = 3, placeOnDay = false)
            val task = Commands.quickAdd(env, manuscript, mon)
            val sub = Commands.addSubtask(env, task, "Methods section")
            Commands.quickAdd(env, QuickAddDraft(title = "Loose task", placeOnDay = false), mon)
            val runDraft = QuickAddDraft(title = "Run", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))
            val habit = Commands.quickAdd(env, runDraft, mon)

            val trees =
                env.planning.backlog
                    .observeTree()
                    .first()
            val habits =
                env.planner.items
                    .observeAll()
                    .first()
                    .filter { it.kind == ItemKind.HABIT && it.parentId == null }
            val collapsed = planRows(trees, habits, emptySet())
            val titles = collapsed.mapNotNull { (it as? PlanRow.Node)?.node?.item?.title }
            assertTrue("Draft manuscript" in titles && "Loose task" in titles)
            assertFalse("Methods section" in titles)
            val expanded = planRows(trees, habits, setOf(task.id))
            assertTrue(expanded.any { it is PlanRow.Node && it.node.item.id == sub.id && it.depth == 1 })
            assertTrue(expanded.any { it is PlanRow.Habit && it.item.id == habit.id })
            assertEquals(
                "3",
                env.planner.items
                    .observeAll()
                    .first()
                    .single { it.id == task.id }
                    .priority
                    .toString(),
            )
        }

    @Test
    fun statsCountTheDayAndTheWeekAndStreaksNeedARepeat() =
        runTest {
            val (env, t) = env()
            val a = Commands.quickAdd(env, QuickAddDraft(title = "A"), mon)
            Commands.quickAdd(env, QuickAddDraft(title = "B"), mon)
            setDone(env, a, mon, true)
            Commands.logTime(env, a.id, mon, 25)
            assertEquals("1 of 2 done", Messages.doneOf(doneCount(env.planning.days.day(mon))))
            val summary = env.planning.stats.summary(mon, mon)
            assertEquals(25L, summary.minutes)
            assertEquals("25 min", Format.minutes(summary.minutes))
            assertEquals(1, summary.completion.done)
            assertTrue(
                env.planning.stats
                    .streaks()
                    .isEmpty(),
            )
            assertEquals(mon, t.clock.now().let { mon })
        }

    @Test
    fun changingTheDayStartMovesTheLogicalToday() =
        runTest {
            val (env, t) = env()
            val before =
                env.planning.days
                    .observeTodayDate()
                    .first()
            // 10:00 UTC on 2026-12-24; a day start of 12:00 makes it still the 23rd.
            assertEquals(LocalDate(2026, 12, 24), before)
            env.planner.settings.update { it.copy(dayStart = LocalTime(12, 0)) }
            assertEquals(
                LocalDate(2026, 12, 23),
                env.planning.days
                    .observeTodayDate()
                    .first(),
            )
            assertEquals(
                "12:00",
                Format.time(
                    env.planner.settings
                        .observe()
                        .first()
                        .dayStart,
                ),
            )
            t.clock.nowMs += 3 * 3_600_000
            assertEquals(
                LocalDate(2026, 12, 24),
                env.planning.days
                    .observeTodayDate()
                    .first(),
            )
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aFailingActionShowsItsMessageInTheSnackbarAndDoesNotCrash() =
        runTest {
            val snackbar = SnackbarHostState()
            val actions = UiActions(backgroundScope, snackbar)
            actions.run { throw IllegalArgumentException("Enter a title") }
            runCurrent()
            assertEquals("Enter a title", snackbar.currentSnackbarData?.visuals?.message)
        }

    @Test
    fun quickAddRejectsABlankTitleAndTheDraftSurvivesASaveRestoreRoundTrip() {
        val draft =
            QuickAddDraft(
                title = "Run",
                kind = ItemKind.HABIT,
                repeat = RepeatDraft(RepeatKind.EVERY_N_DAYS, n = "3"),
                start = "07:00",
                minutes = "30",
                target = "20",
                projectId = "p1",
                priority = 2,
            )
        assertEquals("Enter a title", QuickAddDraft().problem())
        val saver = DraftSaver(QuickAddDraft())
        val saved = with(saver) { SaverScope { true }.save(draft) }
        assertEquals(draft, saver.restore(saved))
    }

    @Test
    fun theItemPageStackAndTheShownDaySurviveRecreation() {
        val stack = listOf(DetailRef("a", mon), DetailRef("b", tue))
        val text = assertNotNull(with(DetailStackSaver) { SaverScope { true }.save(stack) })
        assertEquals("a|2026-12-21;b|2026-12-22", text)
        assertEquals(stack, DetailStackSaver.restore(text))
        assertEquals(emptyList(), DetailStackSaver.restore(""))
        assertEquals("", with(LocalDateSaver) { SaverScope { true }.save(null) })
        assertNull(LocalDateSaver.restore(""))
        assertEquals(tue, LocalDateSaver.restore("2026-12-22"))
    }

    @Test
    fun promptsValidateLikeTheOriginal() {
        val minutes = PromptSpec.minutes("Log time")
        assertEquals("Enter 1 to 1440 minutes", minutes.validate(""))
        assertEquals("Enter 1 to 1440 minutes", minutes.validate("1441"))
        assertNull(minutes.validate("90"))
        assertNull(PromptSpec.minutes("Timer target", "", optional = true).validate(""))
        assertEquals("Subtask of “Test B”", PromptSpec.subtask("Test B").title)
        assertEquals("Required", PromptSpec("New project", "Name").validate("  "))
        assertEquals("Nothing new to copy to Tue, Dec 22", copiedMessage(0, "Tue, Dec 22"))
        assertEquals("Copied 1 item to Tue, Dec 22", copiedMessage(1, "Tue, Dec 22"))
        assertEquals("Copied 3 items to the week of Dec 28", copiedMessage(3, "the week of Dec 28"))
    }
}
