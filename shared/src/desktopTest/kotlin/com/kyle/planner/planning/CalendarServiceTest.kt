package com.kyle.planner.planning

import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** 2026-12-24 (a Thursday) is today in [TestPlanner]. */
private val TODAY = LocalDate(2026, 12, 24)

/** Monday of the six-week grid of December 2026. */
private val GRID = LocalDate(2026, 11, 30)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

private fun at(
    h: Int,
    m: Int = 0,
) = LocalTime(h, m)

private val TABLES = listOf("item", "project", "schedule", "occurrence", "time_entry", "settings", "day_setting", "change_log")

class CalendarServiceTest {
    private val t = TestPlanner("a")
    private val planner = t.planner
    private val planning = Planning(planner)

    private suspend fun item(
        id: String,
        kind: ItemKind = ItemKind.TASK,
        projectId: String? = null,
    ) {
        planner.items.create(Item(id, kind, id, projectId = projectId, sortKey = id))
    }

    private suspend fun habit(
        id: String,
        rule: Recurrence,
        from: LocalDate,
        until: LocalDate? = null,
    ) {
        item(id, ItemKind.HABIT)
        planner.schedules.create(Schedule("s-$id", id, rule, from, until))
    }

    private suspend fun place(
        id: String,
        date: LocalDate,
        start: LocalTime? = null,
        minutes: Int? = null,
    ) {
        planning.backlog.addToDay(id, date, start, minutes)
    }

    private suspend fun line(
        id: String,
        date: LocalDate,
    ) = planning.days
        .day(date)
        .lines
        .firstOrNull { it.item.id == id }

    private suspend fun frameOf(
        id: String,
        date: LocalDate,
    ) = line(id, date)?.let { Triple(it.start, it.minutes, it.status) }

    private suspend fun cascade(
        date: LocalDate,
        on: Boolean,
    ) = planning.timeline.setCascade(date, on)

    private fun rows() = TABLES.associateWith { t.rows(it) }

    // ------------------------------------------ acceptance 1: month against a reference ------------------------------

    /** What the grid must show, worked out from the set-up below without the planning functions. */
    private data class Expected(
        val ids: Set<String>,
        val dot: DayDot,
    )

    private fun reference(date: LocalDate): Expected {
        val daily = date >= day(-10)
        val weekly = date >= day(-30) && date <= day(9) && date.dayOfWeek in setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)
        val third = date >= day(-9) && day(-9).daysUntil(date) % 3 == 0
        val ids = mutableSetOf<String>()
        if (daily) ids += "daily"
        if (weekly) ids += "weekly"
        if (third) ids += "third"
        if (date == day(-3)) ids += listOf("done", "open")
        if (date == day(-2)) ids += "skip"
        if (date == day(6)) ids += listOf("moved", "later")
        return Expected(ids, referenceDot(date, ids))
    }

    private fun referenceDot(
        date: LocalDate,
        ids: Set<String>,
    ): DayDot {
        val done = setOf("daily" to day(-3), "daily" to day(-1), "done" to day(-3), "daily" to day(-10))
        val skipped = setOf("skip" to day(-2), "daily" to day(-5))
        val judged = ids.filter { it to date !in skipped }
        val ticked = judged.count { it to date in done }
        return when {
            judged.isEmpty() -> DayDot.NONE
            date >= TODAY -> listOf(DayDot.LIGHT, DayDot.LIGHT, DayDot.MEDIUM, DayDot.MEDIUM, DayDot.MEDIUM)[judged.size - 1]
            ticked == judged.size -> DayDot.ALL_DONE
            ticked == 0 -> DayDot.NONE_DONE
            else -> DayDot.SOME_DONE
        }
    }

    @Test
    fun aMonthShowsRecurringItemsAndDotsAsTheReferenceComputationAndStoresNothing() =
        runBlocking<Unit> {
            habit("daily", Recurrence.Daily, day(-10))
            habit("weekly", Recurrence.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)), day(-30), day(9))
            habit("third", Recurrence.EveryNDays(3, day(-9)), day(-9))
            listOf("done", "open", "skip", "moved", "later", "gone").forEach { item(it) }
            place("done", day(-3))
            place("open", day(-3))
            place("skip", day(-2))
            place("moved", day(4))
            place("later", day(6), at(9), 30)
            place("gone", day(2))
            planning.days.setStatus("done", day(-3), OccurrenceStatus.DONE)
            planning.days.setStatus("daily", day(-10), OccurrenceStatus.DONE)
            planning.days.setStatus("daily", day(-3), OccurrenceStatus.DONE)
            planning.days.setStatus("daily", day(-1), OccurrenceStatus.DONE)
            planning.days.setStatus("daily", day(-5), OccurrenceStatus.SKIPPED)
            planning.days.setStatus("skip", day(-2), OccurrenceStatus.SKIPPED)
            planning.days.moveToDate("moved", day(4), day(6))
            planner.items.delete("gone")
            val before = rows()

            val range = planning.calendar.range(GRID, GRID.plus(41, DateTimeUnit.DAY))

            assertEquals(42, range.days.size)
            assertEquals(TODAY, range.today)
            range.days.forEachIndexed { i, shown ->
                val date = GRID.plus(i, DateTimeUnit.DAY)
                val expected = reference(date)
                assertEquals(date, shown.date)
                assertEquals(expected.ids, shown.lines.map { it.item.id }.toSet(), "items on $date")
                assertEquals(expected.dot, shown.dot, "dot on $date")
            }
            assertEquals(before, rows(), "reading the calendar writes nothing")
        }

    @Test
    fun aRangeIsAtMostSixWeeks() {
        runBlocking {
            val tooLong = runCatching { planning.calendar.range(GRID, GRID.plus(42, DateTimeUnit.DAY)) }
            assertIs<IllegalArgumentException>(tooLong.exceptionOrNull())
        }
    }

    @Test
    fun theItemsOfATrashedProjectAreOnNoCalendarDay() =
        runBlocking<Unit> {
            planner.projects.create(Project("p", "Trash me", sortKey = "a"))
            item("t", projectId = "p")
            item("h", ItemKind.HABIT, projectId = "p")
            planner.schedules.create(Schedule("s-h", "h", Recurrence.Daily, day(-5)))
            place("t", day(1), at(9), 30)
            place("t", day(-1))
            assertTrue(
                planning.calendar
                    .range(day(-6), day(6))
                    .days
                    .any { it.lines.isNotEmpty() },
            )

            planner.projects.delete("p")

            assertTrue(
                planning.calendar
                    .range(GRID, GRID.plus(41, DateTimeUnit.DAY))
                    .days
                    .all { it.lines.isEmpty() },
            )
        }

    // ------------------------------------------ acceptance 3: move and undo, cascade on and off ----------------------

    private suspend fun twoDays(on: Boolean) {
        listOf("a", "b", "c").forEach { item(it) }
        place("a", day(1), at(9), 60)
        place("b", day(2), at(14), 60)
        place("c", day(2), at(15), 30)
        cascade(day(1), on)
        cascade(day(2), on)
    }

    @Test
    fun withCascadeOnADragToAnotherDayAndTimePushesLinesAndUndoRestoresBothDays() =
        runBlocking<Unit> {
            twoDays(true)

            val result = planning.calendar.drop("a", day(1), day(2), at(14, 30), 60)

            assertIs<MoveResult.Moved>(assertIs<CalendarMove.ToDay>(result).result)
            // placed by the cascade rule: after b, and c is pushed just far enough
            assertEquals(Triple(at(15), 60, OccurrenceStatus.OPEN), frameOf("a", day(2)))
            assertEquals(at(16), line("c", day(2))?.start)
            assertEquals(OccurrenceStatus.MOVED, line("a", day(1))?.status)
            assertTrue(
                planning.calendar
                    .range(day(1), day(1))
                    .days
                    .single()
                    .lines
                    .isEmpty(),
                "moved-away lines are hidden",
            )

            assertTrue(planning.days.undoMove("a", day(1)))

            assertEquals(Triple(at(9), 60, OccurrenceStatus.OPEN), frameOf("a", day(1)))
            assertNull(line("a", day(2)))
            assertEquals(at(14), line("b", day(2))?.start)
            assertEquals(at(15), line("c", day(2))?.start)
        }

    @Test
    fun withCascadeOffADragOnlyMovesTheLineItself() =
        runBlocking<Unit> {
            twoDays(false)

            planning.calendar.drop("a", day(1), day(2), at(14, 30), 60)

            assertEquals(at(14, 30), line("a", day(2))?.start)
            assertEquals(at(14), line("b", day(2))?.start)
            assertEquals(at(15), line("c", day(2))?.start)
            assertTrue(planning.days.undoMove("a", day(1)))
            assertEquals(at(9), line("a", day(1))?.start)
            assertNull(line("a", day(2)))
        }

    @Test
    fun aDragToAnotherDayWithoutANewTimeKeepsTheLinesTimeFrame() =
        runBlocking<Unit> {
            twoDays(true)

            planning.calendar.drop("a", day(1), day(3))

            assertEquals(Triple(at(9), 60, OccurrenceStatus.OPEN), frameOf("a", day(3)))
        }

    @Test
    fun aDragOnTheSameDaySetsTheTimeFrameAndRespectsCascade() =
        runBlocking<Unit> {
            twoDays(true)

            assertEquals(CalendarMove.Retimed, planning.calendar.drop("b", day(2), day(2), at(16), 60))

            assertEquals(at(16), line("b", day(2))?.start)
            assertEquals(CalendarMove.Unchanged, planning.calendar.drop("b", day(2), day(2)))
        }

    @Test
    fun draggingBackToTheOriginalDayUndoesTheMoveAndTakesTheDroppedTime() =
        runBlocking<Unit> {
            twoDays(true)
            planning.calendar.drop("a", day(1), day(2), at(17), 60)

            val result = planning.calendar.drop("a", day(2), day(1), at(11), 60)

            assertIs<MoveResult.Undone>(assertIs<CalendarMove.ToDay>(result).result)
            assertEquals(Triple(at(11), 60, OccurrenceStatus.OPEN), frameOf("a", day(1)))
            assertNull(line("a", day(2)))
        }

    @Test
    fun skippedLinesAreNotDraggedToAnotherDay() =
        runBlocking<Unit> {
            twoDays(true)
            planning.days.setStatus("b", day(2), OccurrenceStatus.SKIPPED)
            val before = rows()

            assertEquals(CalendarMove.Skipped, planning.calendar.drop("b", day(2), day(3), at(8), 60))
            assertEquals(before, rows())
        }

    // ------------------------------------------ D51: Undo move gives a tick back --------------------------------------

    private suspend fun row(
        id: String,
        date: LocalDate,
    ) = planner.occurrences.get(id, date)!!

    private suspend fun doneDays(date: LocalDate) =
        planning.calendar
            .range(date, date)
            .days
            .single()
            .completion.done

    @Test
    fun aTickedLineArrivesUntickedAndUndoMoveGivesTheTickAndItsTimeBack() =
        runBlocking<Unit> {
            item("a")
            place("a", day(-1), at(9), 60)
            planning.days.setStatus("a", day(-1), OccurrenceStatus.DONE)
            val ticked = row("a", day(-1))

            val moved = planning.calendar.drop("a", day(-1), day(2))

            assertTrue(moved is CalendarMove.ToDay && moved.result is MoveResult.Moved, "$moved")
            assertEquals(OccurrenceStatus.OPEN to null, row("a", day(2)).status to row("a", day(2)).completedAt)
            assertEquals(OccurrenceStatus.MOVED to ticked.completedAt, row("a", day(-1)).status to row("a", day(-1)).completedAt)
            // while it is moved it counts as done nowhere
            assertEquals(0, doneDays(day(-1)))

            assertTrue(planning.days.undoMove("a", day(-1)))

            assertEquals(ticked, row("a", day(-1)))
            assertEquals(1, doneDays(day(-1)))
            assertNull(line("a", day(2)))
        }

    @Test
    fun movingATickedLineBackGivesTheTickBackAndMoveToDateDoesTheSame() =
        runBlocking<Unit> {
            twoDays(true)
            planning.days.setStatus("a", day(1), OccurrenceStatus.DONE)
            val ticked = row("a", day(1))

            planning.calendar.drop("a", day(1), day(3))
            planning.calendar.drop("a", day(3), day(1), at(11), 60)
            assertEquals(OccurrenceStatus.DONE to ticked.completedAt, row("a", day(1)).status to row("a", day(1)).completedAt)
            assertEquals(at(11), row("a", day(1)).plannedStart)

            planning.days.moveToTomorrow("a", day(1))
            planning.days.moveToDate("a", day(2), day(1))
            assertEquals(OccurrenceStatus.DONE to ticked.completedAt, row("a", day(1)).status to row("a", day(1)).completedAt)
        }

    @Test
    fun aTickOnTheNewDayStillRefusesUndoAndAnUntickedOrEarlierMoveReopensAsOpen() =
        runBlocking<Unit> {
            item("a")
            item("old")
            place("a", day(0))
            planning.days.setStatus("a", day(0), OccurrenceStatus.DONE)
            planning.days.moveToTomorrow("a", day(0))
            planning.days.setStatus("a", day(1), OccurrenceStatus.DONE)
            assertFalse(planning.days.undoMove("a", day(0)))

            // unticked before the move: nothing to give back
            place("old", day(0))
            planning.days.setStatus("old", day(0), OccurrenceStatus.DONE)
            planning.days.setStatus("old", day(0), OccurrenceStatus.OPEN)
            planning.days.moveToTomorrow("old", day(0))
            // which is also what a MOVED row written by an earlier version looks like
            assertNull(row("old", day(0)).completedAt)
            assertTrue(planning.days.undoMove("old", day(0)))
            assertEquals(OccurrenceStatus.OPEN to null, row("old", day(0)).status to row("old", day(0)).completedAt)
        }

    // ------------------------------------------ acceptance 4: one copy of a habit per day ----------------------------

    @Test
    fun aHabitDroppedOnADayThatHasItIsRefusedAndNothingIsWritten() =
        runBlocking<Unit> {
            habit("run", Recurrence.Daily, day(0))
            habit("swim", Recurrence.Weekdays(setOf(DayOfWeek.FRIDAY)), day(0))
            val before = rows()

            val virtual = planning.calendar.drop("run", day(1), day(2))
            // swim is on Friday the 25th and on Friday the 1st
            val weekly = planning.calendar.drop("swim", day(1), day(8), at(10), 30)

            assertEquals(CalendarMove.ToDay(MoveResult.AlreadyOnTarget), virtual)
            assertEquals(CalendarMove.ToDay(MoveResult.AlreadyOnTarget), weekly)
            assertEquals(before, rows())
        }

    // ------------------------------------------ acceptance 5: the logical day ----------------------------------------

    @Test
    fun withDayStartTwoAnItemAtOneIsAtTheEndOfThePreviousDay() =
        runBlocking<Unit> {
            planner.settings.update { Settings(dayStart = at(2)) }
            item("late")
            item("early")
            place("early", day(0), at(2), 30)
            place("late", day(0), at(1), 30)
            // 00:30 on the 25th is still the 24th
            t.clock.nowMs = TestPlanner.START_MS + (14 * 60 + 30) * 60_000L

            val range = planning.calendar.range(day(0), day(1))

            assertEquals(at(2), range.dayStart)
            assertEquals(day(0), range.today)
            assertEquals(listOf("early", "late"), range.days[0].timed.map { it.item.id })
            assertTrue(range.days[1].lines.isEmpty())
            assertEquals(
                23 * 60,
                TimeMath.startMinute(
                    range.days[0]
                        .timed
                        .last()
                        .occurrence,
                    range.dayStart,
                ),
            )
        }

    // ------------------------------------------ observing ------------------------------------------------------------

    @Test
    fun theObservedRangeFollowsAWrite() =
        runBlocking<Unit> {
            item("a")
            assertTrue(
                planning.calendar
                    .observe(day(0), day(6))
                    .first()
                    .days
                    .all { it.lines.isEmpty() },
            )
            place("a", day(2))
            assertEquals(
                1,
                planning.calendar
                    .observe(day(0), day(6))
                    .first()
                    .days[2]
                    .lines.size,
            )
        }

    // ------------------------------------------ month load on a large database ---------------------------------------

    @Test
    fun aMonthLoadsQuicklyOnADatabaseWithThousandsOfRows() =
        runBlocking<Unit> {
            val file = Files.createTempDirectory("calendar").resolve("planner.db")
            val driver = JvmDriverFactory(file).create()
            var next = 0
            val big = Planner(driver, TestClock(TestPlanner.START_MS), { TimeZone.UTC }, ids = { "r-${++next}" })
            big.writer.write { write ->
                repeat(1500) { i ->
                    val kind = if (i < 60) ItemKind.HABIT else ItemKind.TASK
                    write.items.create(Item("i$i", kind, "Item $i", sortKey = "a%05d".format(i)))
                }
                repeat(60) { i -> write.schedules.create(Schedule("s$i", "i$i", Recurrence.Daily, day(-200))) }
            }
            // 60 habits over 100 days and 2000 one-off lines: 8000 occurrence rows, 2000 time entries
            big.writer.write { write ->
                for (d in 0 until 100) {
                    for (h in 0 until 60) {
                        write.occurrences.create(Lines.create("i$h", day(-d), TimeFrame(at(7), 30), "a"))
                    }
                }
                repeat(2000) { n ->
                    write.occurrences.create(Lines.create("i${60 + n % 1440}", day(n % 90 - 60), TimeFrame(null, null), "a$n"))
                }
            }
            big.writer.write { write ->
                repeat(2000) { n ->
                    write.timeEntries.start("e$n", "i${n % 60}:${day(-(n % 100))}", big.dayClock.now())
                }
            }
            val calendar = Planning(big).calendar
            val grid = GRID to GRID.plus(41, DateTimeUnit.DAY)
            calendar.range(grid.first, grid.second)

            val times = (1..5).map { measureTime { calendar.range(grid.first, grid.second) }.inWholeMilliseconds }
            val month = calendar.range(grid.first, grid.second)

            println("calendar month load, 1500 items / 8000 occurrences / 2000 time entries: $times ms")
            assertTrue(month.days.sumOf { it.lines.size } > 2000)
            assertTrue(times.sorted()[2] < 2000, "median month load $times ms")
            driver.close()
        }
}
