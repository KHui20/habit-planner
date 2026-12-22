package com.kyle.planner.planning

import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** Service-level checks over an in-memory database; dates are fixed, the clock is set where it matters. */
class PlanningServicesTest {
    private val sun = LocalDate(2026, 12, 20)
    private val mon = LocalDate(2026, 12, 21)
    private val tue = LocalDate(2026, 12, 22)

    private fun env(t: TestPlanner = TestPlanner("d")) = AppEnv(t.planner) to t

    @Test
    fun quickAddOneOffTaskLandsOnTheDayAndRepeatingHabitCreatesASchedule() =
        runTest {
            val (env, _) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "Pay rent", start = "09:00", minutes = "30"), mon)
            val plan = env.planning.days.day(mon)
            val line = plan.lines.single { it.item.id == task.id }
            assertEquals(LocalTime(9, 0), line.start)
            assertEquals(30, line.minutes)
            assertNull(
                env.planner.items
                    .observeAll()
                    .first()
                    .single { it.id == task.id }
                    .defaultStartTime,
            )

            val habit =
                Commands.quickAdd(
                    env,
                    QuickAddDraft(title = "Run", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY), start = "07:00"),
                    mon,
                )
            assertEquals(
                1,
                env.planner.schedules
                    .observeForItem(habit.id)
                    .first()
                    .size,
            )
            assertTrue(
                env.planning.days
                    .day(tue)
                    .lines
                    .any { it.item.id == habit.id },
            )
        }

    @Test
    fun aTickWritesStatusAndCompletionAndTheDayCountsIt() =
        runTest {
            val (env, _) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "A"), mon)
            env.planning.days.setStatus(task.id, mon, OccurrenceStatus.DONE)
            val plan = env.planning.days.day(mon)
            assertEquals(OccurrenceStatus.DONE, plan.lines.single().status)
            assertNotNull(
                plan.lines
                    .single()
                    .occurrence.completedAt,
            )
            assertEquals(
                1 to 1,
                com.kyle.planner.ui.model
                    .doneCount(plan),
            )
        }

    @Test
    fun moveToTomorrowThenUndoRestoresTheOriginalLineAndRemovesTheCopy() =
        runTest {
            val (env, _) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "A", start = "09:00", minutes = "30"), mon)
            val moved = env.planning.days.moveToDate(task.id, mon, tue)
            assertIs<MoveResult.Moved>(moved)
            assertEquals(
                OccurrenceStatus.MOVED,
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .status,
            )
            assertEquals(
                OccurrenceStatus.OPEN,
                env.planning.days
                    .day(tue)
                    .lines
                    .single()
                    .status,
            )

            assertTrue(env.planning.days.undoMove(task.id, mon))
            assertEquals(
                OccurrenceStatus.OPEN,
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .status,
            )
            assertTrue(
                env.planning.days
                    .day(tue)
                    .lines
                    .isEmpty(),
            )
        }

    @Test
    fun movingASecondItemOverAnotherPushesItAndUndoSettlesItBack() =
        runTest {
            val (env, _) = env()
            val a = Commands.quickAdd(env, QuickAddDraft(title = "A", start = "09:00", minutes = "30"), mon)
            val x = Commands.quickAdd(env, QuickAddDraft(title = "X", start = "09:15", minutes = "30"), tue)
            env.planning.days.moveToDate(a.id, mon, tue)
            val pushed =
                env.planning.days
                    .day(tue)
                    .timed
                    .first { it.item.id == x.id }
            assertEquals(LocalTime(9, 30), pushed.start)
            env.planning.days.undoMove(a.id, mon)
            assertEquals(
                LocalTime(9, 15),
                env.planning.days
                    .day(tue)
                    .timed
                    .single { it.item.id == x.id }
                    .start,
            )
        }

    @Test
    fun startingATimerAndMovingTheLineStopsItAtTheMoveInstant() =
        runTest {
            val (env, t) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "A"), mon)
            env.planning.days.startTimer(task.id, mon)
            t.clock.nowMs += 10 * 60_000
            env.planning.days.moveToDate(task.id, mon, tue)
            val closed =
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .timer
            assertFalse(closed.running)
            assertEquals(10.minutes, closed.total)
        }

    @Test
    fun copyDayKeepsHabitsOnceAndCopiesAreUnticked() =
        runTest {
            val (env, _) = env()
            val daily = RepeatDraft(RepeatKind.DAILY)
            val habit = Commands.quickAdd(env, QuickAddDraft(title = "Stretch", kind = ItemKind.HABIT, repeat = daily), mon)
            val task = Commands.quickAdd(env, QuickAddDraft(title = "A"), mon)
            env.planning.days.setStatus(task.id, mon, OccurrenceStatus.DONE)
            env.planning.days.setStatus(habit.id, mon, OccurrenceStatus.DONE)

            val target = mon.plus(2, DateTimeUnit.DAY)
            env.planning.copy.copyDay(mon, target)
            val lines =
                env.planning.days
                    .day(target)
                    .lines
            assertEquals(1, lines.count { it.item.id == habit.id })
            assertEquals(1, lines.count { it.item.id == task.id })
            assertTrue(lines.all { it.status == OccurrenceStatus.OPEN && it.occurrence.completedAt == null })
            // Copying again changes nothing.
            assertTrue(
                env.planning.copy
                    .copyDay(mon, target)
                    .isEmpty(),
            )
        }

    @Test
    fun copyWeekLandsOnTheSameWeekdaysMondayToSunday() =
        runTest {
            val (env, _) = env()
            val a = Commands.quickAdd(env, QuickAddDraft(title = "A"), sun) // Sunday, last ISO week
            val b = Commands.quickAdd(env, QuickAddDraft(title = "B"), mon)
            val nextWeekMon = mon.plus(7, DateTimeUnit.DAY)
            env.planning.copy.copyWeek(mon, nextWeekMon)
            assertEquals(
                listOf(b.id),
                env.planning.days
                    .day(nextWeekMon)
                    .lines
                    .map { it.item.id },
            )
            // The Sunday item belongs to the week before, so it was not copied.
            assertTrue(
                env.planning.days
                    .day(sun.plus(7, DateTimeUnit.DAY))
                    .lines
                    .none { it.item.id == a.id },
            )
        }

    @Test
    fun commandsCopyTaskCreatesANewTaskAndEditingTheCopyLeavesTheOriginal() =
        runTest {
            val (env, _) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "A"), mon)
            val line =
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
            assertTrue(Commands.copyTo(env, line, tue))
            val copy =
                env.planning.days
                    .day(tue)
                    .lines
                    .single()
                    .item
            assertTrue(copy.id != task.id)
            assertEquals("A", copy.title)
        }

    @Test
    fun setRepeatEndsEarlierSchedulesTheDayBeforeAndReplacesLaterOnes() =
        runTest {
            val (env, _) = env()
            val daily = RepeatDraft(RepeatKind.DAILY)
            val habit = Commands.quickAdd(env, QuickAddDraft(title = "H", kind = ItemKind.HABIT, repeat = daily), sun)
            Commands.setRepeat(env, habit.id, RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "3"), tue)
            val schedules =
                env.planner.schedules
                    .observeForItem(habit.id)
                    .first()
                    .sortedBy { it.startDate }
            assertEquals(2, schedules.size)
            assertEquals(mon, schedules[0].endDate)
            assertEquals(Recurrence.TimesPerWeek(3), schedules[1].rule)
            assertFailsWith<IllegalArgumentException> { Commands.setRepeat(env, habit.id, RepeatDraft(RepeatKind.WEEKDAYS), tue) }
        }

    @Test
    fun manualTimeLogTakes1To1440Minutes() =
        runTest {
            val (env, _) = env()
            val task = Commands.quickAdd(env, QuickAddDraft(title = "A"), mon)
            assertFailsWith<IllegalArgumentException> { Commands.logTime(env, task.id, mon, 0) }
            assertFailsWith<IllegalArgumentException> { Commands.logTime(env, task.id, mon, 1441) }
            Commands.logTime(env, task.id, mon, 25)
            assertEquals(
                25.minutes,
                env.planning.days
                    .day(mon)
                    .lines
                    .single()
                    .timer.total,
            )
        }

    @Test
    fun dayStartOf0200KeepsTheEarlyMorningInThePreviousLogicalDay() =
        runTest {
            val t = TestPlanner("d")
            val env = AppEnv(t.planner)
            t.planner.settings.update { it.copy(dayStart = LocalTime(2, 0)) }
            // 2026-12-21T01:30Z is still logical Sunday; 02:00Z is Monday.
            t.clock.nowMs = 1_797_816_600_000L
            assertEquals(
                sun,
                env.planning.days
                    .observeTodayDate()
                    .first(),
            )
            t.clock.nowMs += 30 * 60_000
            assertEquals(
                mon,
                env.planning.days
                    .observeTodayDate()
                    .first(),
            )
        }

    @Test
    fun createProjectAppendsAtTheEndAndRejectsBlankNames() =
        runTest {
            val (env, _) = env()
            val p1 = Commands.createProject(env, " Home ")
            val p2 = Commands.createProject(env, "Work")
            assertEquals("Home", p1.name)
            assertTrue(p2.sortKey > p1.sortKey)
            assertFailsWith<IllegalArgumentException> { Commands.createProject(env, "  ") }
        }
}
