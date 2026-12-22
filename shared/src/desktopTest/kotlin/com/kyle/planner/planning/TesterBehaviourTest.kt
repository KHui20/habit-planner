@file:Suppress("MaxLineLength", "LargeClass", "LongMethod", "FunctionNaming")

package com.kyle.planner.planning

import com.kyle.planner.data.ApplyOutcome
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.data.toDomainOrNull
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.time.LogicalDay
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Tester (T-019): probes for the rules of docs/spec/behaviour-rules.md and the CP1 script, written against the
 * public service API only. The in-memory clock starts at 2026-12-24T10:00Z (a Thursday), zone UTC, day start 00:00.
 * Tests prefixed `known` confirm the open items the Developer already listed; they are not defects by themselves.
 */
class TesterBehaviourTest {
    private val today = LocalDate(2026, 12, 24)
    private val tomorrow = today.plus(1, DateTimeUnit.DAY)
    private val yesterday = today.plus(-1, DateTimeUnit.DAY)

    private fun setup() = TestPlanner("d").let { it to AppEnv(it.planner) }

    private suspend fun AppEnv.add(
        title: String,
        start: String = "",
        minutes: Int? = null,
        date: LocalDate = today,
        kind: ItemKind = ItemKind.TASK,
        repeat: RepeatDraft = RepeatDraft(),
        target: String = "",
    ): Item =
        Commands.quickAdd(
            this,
            QuickAddDraft(title = title, kind = kind, repeat = repeat, start = start, minutes = minutes?.toString() ?: "", target = target),
            date,
        )

    private suspend fun AppEnv.line(
        title: String,
        date: LocalDate = today,
    ) = planning.days
        .day(date)
        .lines
        .first { it.item.title == title }

    private suspend fun AppEnv.span(
        title: String,
        date: LocalDate = today,
    ): String {
        val l = line(title, date)
        val s = l.start ?: return "untimed"
        val end = s.toSecondOfDay() / 60 + (l.minutes ?: 1)

        fun f(m: Int) = "%02d:%02d".format((m / 60) % 24, m % 60)
        return "${f(s.toSecondOfDay() / 60)}-${f(end)}" + if (l.startDayOffset > 0) " +${l.startDayOffset}d" else ""
    }

    // ---------------- §1 days and time ----------------

    @Test
    fun s1_logicalDayAt0200IsPreviousDayBeforeTheStartAndSameDayFrom() {
        val berlin = TimeZone.of("Europe/Berlin")
        val d = LocalDate(2026, 12, 24)
        val start = LocalTime(2, 0)
        assertEquals(LocalDate(2026, 12, 23), LogicalDay.of(Instant.parse("2026-12-24T00:59:59Z"), berlin, start))
        assertEquals(d, LogicalDay.of(Instant.parse("2026-12-24T01:00:00Z"), berlin, start))
        assertEquals(d, LogicalDay.of(Instant.parse("2026-12-24T22:59:59Z"), berlin, start))
        assertEquals(d, LogicalDay.of(Instant.parse("2026-12-25T00:59:59Z"), berlin, start))
        assertEquals(LocalDate(2026, 12, 25), LogicalDay.of(Instant.parse("2026-12-25T01:00:00Z"), berlin, start))
    }

    @Test
    fun s1_dayStartInsideSpringForwardGapShiftsByTheGap() {
        val ny = TimeZone.of("America/New_York")
        // 2027-03-14: 02:00 EST jumps to 03:00 EDT; 02:30 does not exist -> 03:30 EDT = 07:30Z (PD-12)
        assertEquals(Instant.parse("2027-03-14T07:30:00Z"), LogicalDay.startOf(LocalDate(2027, 3, 14), ny, LocalTime(2, 30)))
        // the day is 23 hours long with a 00:00 start
        val r = LogicalDay.rangeOf(LocalDate(2027, 3, 14), ny, LocalTime(0, 0))
        assertEquals(23.hours, r.endExclusive - r.start)
    }

    @Test
    fun s1_fallBackOverlapDayIs25HoursAndTheLogicalDayIsConsistentAroundTheAmbiguousStart() {
        val ny = TimeZone.of("America/New_York")
        val d = LocalDate(2026, 11, 1) // 02:00 EDT -> 01:00 EST
        val r = LogicalDay.rangeOf(d, ny, LocalTime(0, 0))
        assertEquals(25.hours, r.endExclusive - r.start)
        // ambiguous day start 01:30: whichever instant is chosen, the day boundary must be self-consistent
        val s = LogicalDay.startOf(d, ny, LocalTime(1, 30))
        assertEquals(d, LogicalDay.of(s, ny, LocalTime(1, 30)))
        assertEquals(d.plus(-1, DateTimeUnit.DAY), LogicalDay.of(s - 1.seconds, ny, LocalTime(1, 30)))
    }

    @Test
    fun s1_weeksRunMondayToSunday() {
        assertEquals(LocalDate(2026, 12, 21), LocalDate(2026, 12, 27).isoWeekStart())
        assertEquals(LocalDate(2026, 12, 21), LocalDate(2026, 12, 21).isoWeekStart())
        assertEquals(LocalDate(2026, 12, 27), LocalDate(2026, 12, 21).isoWeekEnd())
    }

    @Test
    fun s1_dayStartSettingMovesToday_B9() =
        runTest {
            val (t, env) = setup()
            t.clock.nowMs = Instant.parse("2026-12-24T01:00:00Z").toEpochMilliseconds()
            assertEquals(today, env.planner.today())
            env.planner.settings.update { it.copy(dayStart = LocalTime(2, 0)) }
            assertEquals(yesterday, env.planner.today())
            t.clock.nowMs = Instant.parse("2026-12-24T02:00:00Z").toEpochMilliseconds()
            assertEquals(today, env.planner.today())
        }

    // ---------------- §2 items, occurrences, status ----------------

    @Test
    fun s2_occurrenceIdIsItemColonDateAndAHabitAppearsOncePerDay() =
        runTest {
            val (_, env) = setup()
            assertEquals("abc:2026-12-24", OccurrenceId.of("abc", today))
            val h = env.add("Stretch", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))
            assertEquals(
                1,
                env.planning.days
                    .day(today)
                    .lines
                    .count { it.item.id == h.id },
            )
            // copy day twice onto the same target: still one line, second copy adds nothing
            env.planning.copy.copyDay(today, tomorrow)
            env.planning.copy.copyDay(today, tomorrow)
            assertEquals(
                1,
                env.planning.days
                    .day(tomorrow)
                    .lines
                    .count { it.item.id == h.id },
            )
        }

    @Test
    fun s2_tickWritesStatusAndCompletedAtTogetherAndUntickClearsBoth() =
        runTest {
            val (_, env) = setup()
            val a = env.add("Test A")
            env.planning.days.setStatus(a.id, today, OccurrenceStatus.DONE)
            val done = assertNotNull(env.planner.occurrences.get(a.id, today))
            assertEquals(OccurrenceStatus.DONE, done.status)
            assertNotNull(done.completedAt)
            env.planning.days.setStatus(a.id, today, OccurrenceStatus.OPEN)
            val open = assertNotNull(env.planner.occurrences.get(a.id, today))
            assertEquals(OccurrenceStatus.OPEN, open.status)
            assertNull(open.completedAt)
            env.planning.days.setStatus(a.id, today, OccurrenceStatus.DONE)
            assertEquals(OccurrenceStatus.DONE, env.line("Test A").status)
        }

    @Test
    fun s2_unfinishedTaskStaysOnItsDayAsMissedAndMoveToTodayPlacesIt_A28() =
        runTest {
            val (_, env) = setup()
            val b = env.add("Test B", date = yesterday)
            val plan = env.planning.days.day(today)
            assertTrue(plan.missed.any { it.item.id == b.id }, "yesterday's open task is Missed today")
            assertFalse(plan.lines.any { it.item.id == b.id }, "nothing rolls over by itself")
            assertTrue(
                env.planning.days
                    .day(yesterday)
                    .lines
                    .any { it.item.id == b.id },
            )
            env.planning.days.moveToDate(b.id, yesterday, today)
            val after = env.planning.days.day(today)
            assertTrue(after.lines.any { it.item.id == b.id })
            assertFalse(after.missed.any { it.item.id == b.id })
            assertEquals(
                OccurrenceStatus.MOVED,
                env.planning.days
                    .day(yesterday)
                    .lines
                    .single { it.item.id == b.id }
                    .status,
            )
        }

    @Test
    fun s2_subTasksAreTickedManuallyParentShowsKofN_A10() =
        runTest {
            val (_, env) = setup()
            val b = env.add("Test B")
            val p1 = Commands.addSubtask(env, b, "part 1")
            Commands.addSubtask(env, b, "part 2")
            env.planning.backlog.addToDay(p1.id, today)
            env.planning.days.setStatus(p1.id, today, OccurrenceStatus.DONE)
            val parent = env.line("Test B")
            assertEquals(OccurrenceStatus.OPEN, parent.status, "parent never auto-completes")
            assertEquals(Progress(1, 2), parent.progress)
            // tick both: parent still open (D12)
            val p2 =
                env.planner.items
                    .observeAll()
                    .first()
                    .single { it.title == "part 2" }
            env.planning.backlog.addToDay(p2.id, today)
            env.planning.days.setStatus(p2.id, today, OccurrenceStatus.DONE)
            assertEquals(OccurrenceStatus.OPEN, env.line("Test B").status)
        }

    @Test
    fun s2_recurrenceRules_A6_andTimesPerWeek() =
        runTest {
            val (_, env) = setup()
            val gym =
                env.add(
                    "Gym",
                    kind = ItemKind.HABIT,
                    repeat = RepeatDraft(RepeatKind.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)),
                )
            val onDays =
                (0..6).map { today.plus(it, DateTimeUnit.DAY) }.filter { d ->
                    env.planning.days.day(d).lines.any {
                        it.item.id ==
                            gym.id
                    }
                }
            assertEquals(
                listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
                onDays.map { it.dayOfWeek }.sortedBy { it.ordinal },
            )
            val every3 = env.add("Water", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.EVERY_N_DAYS, n = "3"))
            val hits =
                (0..8).map { today.plus(it, DateTimeUnit.DAY) }.filter { d ->
                    env.planning.days.day(d).lines.any {
                        it.item.id ==
                            every3.id
                    }
                }
            assertEquals(listOf(0, 3, 6), hits.map { today.daysUntil(it) })
        }

    // ---------------- §3 timers and time log ----------------

    @Test
    fun s3_oneTimerAtATime_A12() =
        runTest {
            val (t, env) = setup()
            val s = env.add("Stretch", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))
            val a = env.add("Test A")
            env.planning.days.startTimer(s.id, today)
            t.clock.nowMs += 20_000
            env.planning.days.startTimer(a.id, today)
            assertFalse(env.line("Stretch").timer.running)
            assertTrue(env.line("Test A").timer.running)
            assertEquals(
                1,
                env.planner.timeEntries
                    .observeRunning()
                    .first()
                    .size,
            )
        }

    @Test
    fun s3_pauseThenResumeSumsToTwoMinutesNotThree_A13() =
        runTest {
            val (t, env) = setup()
            val a = env.add("Test A")
            val e1 = env.planning.days.startTimer(a.id, today)
            t.clock.nowMs += 60_000
            env.planning.days.stopTimer(e1.id)
            t.clock.nowMs += 60_000 // paused for a minute
            val e2 = env.planning.days.startTimer(a.id, today)
            t.clock.nowMs += 60_000
            env.planning.days.stopTimer(e2.id)
            val line = env.line("Test A")
            assertEquals(2.minutes, line.timer.total)
            assertFalse(line.timer.running)
        }

    @Test
    fun s3_runningTimerSurvivesRestartAndKeepsCounting_A14() =
        runTest {
            val (t, env) = setup()
            val s = env.add("Stretch", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))
            env.planning.days.startTimer(s.id, today)
            t.clock.nowMs += 60_000
            // "restart": a brand new Planner over the same database file/driver
            val reopened =
                AppEnv(
                    com.kyle.planner.data.Planner(
                        driver = t.driver,
                        clock = t.clock,
                        timeZones = { TimeZone.UTC },
                        deviceIds = { "d" },
                        context = kotlin.coroutines.EmptyCoroutineContext,
                    ),
                )
            val line = reopened.line("Stretch")
            assertTrue(line.timer.running)
            t.clock.nowMs += 60_000
            assertEquals(2.minutes, reopened.line("Stretch").timer.totalAt(t.clock.now()))
        }

    @Test
    fun s3_manualLogTakes1To1440NotZeroAndTargetReachedDoesNotTick_A15() =
        runTest {
            val (_, env) = setup()
            val s = env.add("Stretch", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY), target = "5")
            val ex = assertFailsWith<IllegalArgumentException> { env.planning.timeLog.logTime(s.id, today, 0) }
            assertTrue(ex.message!!.contains("Enter 1 to 1440 minutes"), ex.message)
            assertFailsWith<IllegalArgumentException> { env.planning.timeLog.logTime(s.id, today, 1441) }
            env.planning.timeLog.logTime(s.id, today, 5)
            val line = env.line("Stretch")
            assertEquals(5.minutes, line.timer.total)
            assertEquals(OccurrenceStatus.OPEN, line.status, "reaching the target must not tick")
            env.planning.timeLog.logTime(s.id, today, 1440)
            assertEquals(1445.minutes, env.line("Stretch").timer.total)
        }

    @Test
    fun s3_movingALineWithARunningTimerStopsItAtTheMoveInstant() =
        runTest {
            val (t, env) = setup()
            val a = env.add("Test A")
            val e = env.planning.days.startTimer(a.id, today)
            t.clock.nowMs += 5 * 60_000
            env.planning.days.moveToTomorrow(a.id, today)
            val stopped = assertNotNull(env.planner.timeEntries.get(e.id))
            assertEquals(t.clock.now(), stopped.endedAt)
        }

    @Test
    fun s3_timerRunningAcrossMidnightIsAttributedToTheOccurrenceDay_PD4() =
        runTest {
            val (t, env) = setup()
            val a = env.add("Late")
            t.clock.nowMs = Instant.parse("2026-12-24T23:50:00Z").toEpochMilliseconds()
            val e = env.planning.days.startTimer(a.id, today)
            t.clock.nowMs += 20 * 60_000
            env.planning.days.stopTimer(e.id)
            val s = env.planning.stats.summary(today, tomorrow)
            assertEquals(20L, s.minutesByDay[today])
            assertEquals(0L, s.minutesByDay[tomorrow])
        }

    // ---------------- §4 time frames, placement, cascade ----------------

    private suspend fun AppEnv.lectureLunchReview() {
        add("Lecture", "09:00", 60)
        add("Lunch", "10:00", 30)
        add("Review", "10:30", 45)
    }

    @Test
    fun s4_B1_scheduleListsInOrderWithTimes() =
        runTest {
            val (_, env) = setup()
            env.lectureLunchReview()
            assertEquals(
                listOf("Lecture", "Lunch", "Review"),
                env.planning.days
                    .day(today)
                    .timed
                    .map { it.item.title },
            )
            assertEquals("09:00-10:00", env.span("Lecture"))
            assertEquals("10:00-10:30", env.span("Lunch"))
            assertEquals("10:30-11:15", env.span("Review"))
            assertTrue(
                env.planning.days
                    .day(today)
                    .cascadeTimes,
                "new days start with Cascade times on",
            )
        }

    @Test
    fun s4_B2_resizeWithCascadeOnRepacksDownstream_B3_reorder_B4_cascadeOff() =
        runTest {
            val (_, env) = setup()
            env.lectureLunchReview()
            val lecture = env.line("Lecture").item.id
            val review = env.line("Review").item.id
            env.planning.timeline.resize(lecture, today, 90)
            assertEquals("09:00-10:30", env.span("Lecture"))
            assertEquals("10:30-11:00", env.span("Lunch"))
            assertEquals("11:00-11:45", env.span("Review"))
            // B3: drag Review above Lunch
            env.planning.timeline.moveTo(review, today, 1)
            assertEquals(
                listOf("Lecture", "Review", "Lunch"),
                env.planning.days
                    .day(today)
                    .timed
                    .map { it.item.title },
            )
            assertEquals("09:00-10:30", env.span("Lecture"))
            assertEquals("10:30-11:15", env.span("Review"))
            assertEquals("11:15-11:45", env.span("Lunch"))
            // B4: cascade off, shrink Lecture: only Lecture changes
            env.planning.timeline.setCascade(today, false)
            assertFalse(
                env.planning.days
                    .day(today)
                    .cascadeTimes,
            )
            env.planning.timeline.resize(lecture, today, 60)
            assertEquals("09:00-10:00", env.span("Lecture"))
            assertEquals("10:30-11:15", env.span("Review"))
            assertEquals("11:15-11:45", env.span("Lunch"))
        }

    @Test
    fun s4_timedLineWithNoDurationCountsAsOneMinuteAndNeverOverlaps() =
        runTest {
            val (_, env) = setup()
            env.add("First", "09:00")
            env.add("Second", "09:00", 30)
            assertEquals("09:00-09:01", env.span("First"))
            assertEquals("09:01-09:31", env.span("Second"))
        }

    @Test
    fun s4_cascadeOffAddIntoOccupiedSlotNeverShiftsAnotherLine() =
        runTest {
            val (_, env) = setup()
            env.add("Fixed", "09:00", 60)
            env.planning.timeline.setCascade(today, false)
            env.add("Newer", "09:30", 30)
            assertEquals("09:00-10:00", env.span("Fixed"))
        }

    @Test
    fun s4_linesPushedPastMidnightKeepOrderShowPlusOneDayAndNeverWrap() =
        runTest {
            val (_, env) = setup()
            env.add("Late", "23:30", 60)
            env.add("Later", "23:45", 30)
            assertEquals("23:30-00:30", env.span("Late"))
            val later = env.line("Later")
            assertEquals(1, later.startDayOffset)
            assertEquals(LocalTime(0, 30), later.start)
            assertEquals(
                listOf("Late", "Later"),
                env.planning.days
                    .day(today)
                    .timed
                    .map { it.item.title },
            )
            // copying keeps +1 day and does not wrap to the morning
            env.planning.copy.copyDay(today, tomorrow)
            assertEquals(
                listOf("Late", "Later"),
                env.planning.days
                    .day(tomorrow)
                    .timed
                    .map { it.item.title },
            )
            assertEquals(1, env.line("Later", tomorrow).startDayOffset)
        }

    // ---------------- §5 moves, snooze, Undo ----------------

    @Test
    fun s5_snoozeMakesMovedLineReadOnlyAndRefusesEveryWriteExceptUndo_A21() =
        runTest {
            val (_, env) = setup()
            val g = env.add("Gym")
            env.planning.days.moveToTomorrow(g.id, today)
            val src = env.line("Gym")
            assertEquals(OccurrenceStatus.MOVED, src.status)
            assertTrue(src.readOnly)
            assertEquals(tomorrow, src.occurrence.movedTo)
            assertEquals(OccurrenceStatus.OPEN, env.line("Gym", tomorrow).status)
            assertFailsWith<Exception> { env.planning.days.setStatus(g.id, today, OccurrenceStatus.DONE) }
            assertFailsWith<Exception> { env.planning.days.startTimer(g.id, today) }
            // add-to-day on the same day must not resurrect a MOVED line
            val added = runCatching { env.planning.backlog.addToDay(g.id, today) }
            assertTrue(added.isFailure || added.getOrNull() == null)
            assertEquals(OccurrenceStatus.MOVED, env.line("Gym").status)
            assertFailsWith<Exception> { env.planning.timeline.resize(g.id, today, 30) }
            assertFailsWith<Exception> { env.planning.timeLog.logTime(g.id, today, 5) }
            // the only allowed write
            assertTrue(env.planning.days.undoMove(g.id, today))
            assertEquals(OccurrenceStatus.OPEN, env.line("Gym").status)
            assertFalse(
                env.planning.days
                    .day(tomorrow)
                    .lines
                    .any { it.item.id == g.id },
                "target line removed by Undo",
            )
        }

    @Test
    fun s5_B8_undoMoveRestoresLunchAtItsOldTimeWithoutOverlap() =
        runTest {
            val (_, env) = setup()
            env.lectureLunchReview()
            val lunch = env.line("Lunch").item.id
            env.planning.days.moveToDate(lunch, today, tomorrow.plus(3, DateTimeUnit.DAY))
            assertEquals(OccurrenceStatus.MOVED, env.line("Lunch").status)
            assertTrue(env.planning.days.undoMove(lunch, today))
            assertEquals("10:00-10:30", env.span("Lunch"))
            assertNoOverlap(env, today)
        }

    @Test
    fun s5_undoSettlesPushedLinesAndLeavesLinesAddedOrEditedAfterTheMove() =
        runTest {
            val (_, env) = setup()
            env.add("Target1", "09:00", 60, date = tomorrow)
            val mover = env.add("Mover", "09:30", 60)
            env.planning.days.moveToTomorrow(mover.id, today)
            // Mover lands 10:00 on tomorrow (pushed after Target1) - no overlap
            assertNoOverlap(env, tomorrow)
            val before = env.span("Target1", tomorrow)
            assertEquals("09:00-10:00", before)
            assertTrue(env.planning.days.undoMove(mover.id, today))
            assertEquals("09:30-10:30", env.span("Mover"))
            assertEquals("09:00-10:00", env.span("Target1", tomorrow))
        }

    @Test
    fun s5_undoMoveIsRefusedOnceTheMovedLineWasTickedAndMovingBackIsUndoWhileUntouched() =
        runTest {
            val (_, env) = setup()
            val a = env.add("A")
            env.planning.days.moveToTomorrow(a.id, today)
            env.planning.days.setStatus(a.id, tomorrow, OccurrenceStatus.DONE)
            assertFalse(env.planning.days.undoMove(a.id, today), "ticked on the new day: Undo refused")
            assertEquals(OccurrenceStatus.MOVED, env.line("A").status)

            val b = env.add("B")
            env.planning.days.moveToTomorrow(b.id, today)
            // moving it back to the original day is an Undo while the target is untouched
            val back = env.planning.days.moveToDate(b.id, tomorrow, today)
            assertTrue(back is MoveResult.Undone, "got $back")
            assertEquals(OccurrenceStatus.OPEN, env.line("B").status)
        }

    // ---------------- §6 copy ----------------

    @Test
    fun s6_copyDayIsUntickedHabitOnceCopyEditDoesNotChangeOriginal_A16_A17_A18() =
        runTest {
            val (_, env) = setup()
            val a = env.add("Test A")
            val s = env.add("Stretch", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))
            env.planning.days.setStatus(a.id, today, OccurrenceStatus.DONE)
            env.planning.days.setStatus(s.id, today, OccurrenceStatus.DONE)
            env.planning.timeLog.logTime(a.id, today, 10)
            val dayAfter = today.plus(2, DateTimeUnit.DAY)
            env.planning.copy.copyDay(today, dayAfter)
            val plan = env.planning.days.day(dayAfter)
            assertEquals(1, plan.lines.count { it.item.id == s.id }, "Stretch appears only once")
            assertTrue(plan.lines.isNotEmpty() && plan.lines.all { it.status == OccurrenceStatus.OPEN }, "all unticked")
            assertTrue(plan.lines.all { it.timer.total == 0.minutes }, "no logged time copied")
            // Commands.copyTo (item copy) makes a separate item; editing it leaves the original alone
            val line = env.line("Test A")
            assertTrue(Commands.copyTo(env, line, tomorrow))
            val copy = env.line("Test A", tomorrow)
            assertEquals(OccurrenceStatus.OPEN, copy.status)
            env.planner.items.update(copy.item.id) { it.copy(title = "Copy edited") }
            assertEquals("Test A", env.line("Test A").item.title)
            assertEquals(OccurrenceStatus.DONE, env.line("Test A").status)
            assertEquals("Copy edited", env.line("Copy edited", tomorrow).item.title)
        }

    @Test
    fun s6_copyWeekLandsOnSameWeekdays_A19() =
        runTest {
            val (_, env) = setup()
            val mon = LocalDate(2026, 12, 21)
            env.add("Mon thing", date = mon)
            env.add("Thu thing", date = today)
            env.add("Sun thing", date = LocalDate(2026, 12, 27))
            val nextMon = mon.plus(7, DateTimeUnit.DAY)
            env.planning.copy.copyWeek(mon, nextMon)
            for ((title, d) in listOf(
                "Mon thing" to nextMon,
                "Thu thing" to today.plus(7, DateTimeUnit.DAY),
                "Sun thing" to LocalDate(2027, 1, 3),
            )) {
                assertTrue(
                    env.planning.days.day(d).lines.any {
                        it.item.title == title || it.item.id.isNotEmpty() && it.item.title == title
                    },
                    "$title on $d",
                )
            }
            assertFalse(
                env.planning.days
                    .day(nextMon.plus(1, DateTimeUnit.DAY))
                    .lines
                    .any { it.item.title == "Mon thing" },
            )
        }

    @Test
    fun s6_copiesSkipItemsMovedAwayOnTheTargetDay() =
        runTest {
            val (_, env) = setup()
            val x = env.add("Shared task", date = today)
            env.planning.backlog.addToDay(x.id, tomorrow)
            val dayAfter = tomorrow.plus(1, DateTimeUnit.DAY)
            env.planning.days.moveToDate(x.id, tomorrow, dayAfter) // tomorrow's line is MOVED away
            assertEquals(OccurrenceStatus.MOVED, env.line("Shared task", tomorrow).status)
            env.planning.copy.copyDay(today, tomorrow)
            env.planning.copy.copyOccurrence(x.id, today, tomorrow)
            assertEquals(OccurrenceStatus.MOVED, env.line("Shared task", tomorrow).status, "MOVED line untouched by the copy")
            assertEquals(dayAfter, env.line("Shared task", tomorrow).occurrence.movedTo)
        }

    @Test
    fun known_copyKeepsThePlannedTimeFrame_specSaysNoTimeCopied() =
        runTest {
            val (_, env) = setup()
            val a = env.add("Timed", "09:00", 30)
            env.planning.copy.copyOccurrence(a.id, today, tomorrow)
            // behaviour-rules section 6 reads "no time copied"; 0.1.0 keeps the planned start (open question)
            assertEquals("09:00-09:30", env.span("Timed", tomorrow))
        }

    // ---------------- §8 stats ----------------

    @Test
    fun s8_completionIgnoresTodayAndSkippedAndDoneOfN_A22_A23() =
        runTest {
            val (_, env) = setup()
            val d1 = today.plus(-2, DateTimeUnit.DAY)
            val d2 = yesterday
            val done = env.add("Done old", date = d1)
            env.planning.days.setStatus(done.id, d1, OccurrenceStatus.DONE)
            val missed = env.add("Missed old", date = d2)
            val skipped = env.add("Skipped old", date = d2)
            env.planning.days.setStatus(skipped.id, d2, OccurrenceStatus.SKIPPED)
            env.add("Open today", date = today)
            val c =
                env.planning.stats
                    .summary(d1, today)
                    .completion
            assertEquals(1, c.done)
            assertEquals(1, c.missed, "only the open line on a past day is missed")
            assertEquals(1, c.skipped)
            assertEquals(50, c.percent)
            assertNotNull(missed)
            // today is not judged: a fresh app with only an open task today has no percentage
            val (_, env2) = setup()
            env2.add("Only today")
            assertNull(
                env2.planning.stats
                    .summary(today, today)
                    .completion.percent,
            )
        }

    @Test
    fun s8_streakCountsDoneDaysSkippedDoesNotBreakIt_A22_A23() =
        runTest {
            val (_, env) = setup()
            val h = env.add("Stretch", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))
            // done today, skipped yesterday, done the day before
            env.planning.days.setStatus(h.id, today, OccurrenceStatus.DONE)
            env.planning.days.setStatus(h.id, yesterday, OccurrenceStatus.SKIPPED)
            env.planning.days.setStatus(h.id, yesterday.plus(-1, DateTimeUnit.DAY), OccurrenceStatus.DONE)
            val s =
                env.planning.stats
                    .streaks()
                    .getValue(h.id)
            assertEquals(Streak(2, StreakUnit.DAYS), s)
            // an open (missed) past day breaks it
            val (_, env2) = setup()
            val h2 = env2.add("Run", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))
            env2.planning.days.setStatus(h2.id, today, OccurrenceStatus.DONE)
            assertEquals(
                Streak(1, StreakUnit.DAYS),
                env2.planning.stats
                    .streaks()
                    .getValue(h2.id),
            )
        }

    @Test
    fun s8_quotaHabitsStreakInWeeksAndAreNotJudgedPerDay() =
        runTest {
            val (_, env) = setup()
            val q = env.add("Lift", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "2"))
            env.planning.days.setStatus(q.id, today, OccurrenceStatus.DONE)
            env.planning.days.setStatus(q.id, yesterday, OccurrenceStatus.DONE)
            val s =
                env.planning.stats
                    .streaks()
                    .getValue(q.id)
            assertEquals(StreakUnit.WEEKS, s.unit)
            assertEquals(1, s.count)
            // quota habits are excluded from completion %
            assertEquals(
                0,
                env.planning.stats
                    .summary(yesterday.plus(-3, DateTimeUnit.DAY), today)
                    .completion.missed,
            )
        }

    // ---------------- §9 change log and merge ----------------

    @Test
    fun s9_hlcNeverMovesBackwardsWhenTheClockIsSetBack() =
        runTest {
            val (t, env) = setup()
            env.add("One")
            val h1 = env.planner.writer.lastHlc()
            t.clock.nowMs -= 3.hours.inWholeMilliseconds
            env.add("Two")
            val h2 = env.planner.writer.lastHlc()
            assertTrue(h2 > h1, "$h2 must be greater than $h1")
        }

    @Test
    fun s9_remoteChangesMoreThan24hAheadAreQuarantinedAndAcceptedOnceTheClockCatchesUp() =
        runTest {
            val (t, env) = setup()
            val far = Hlc(t.clock.nowMs + 25.hours.inWholeMilliseconds, 0, "x")
            val c = Change("c1", "x", far, FieldKey("project", "p", "name"), JsonPrimitive("Far"))
            assertEquals(listOf(ApplyOutcome.QUARANTINED), env.planner.writer.applyRemote(listOf(c)))
            assertNull(env.planner.projects.get("p"))
            t.clock.nowMs += 2.hours.inWholeMilliseconds
            assertEquals(listOf(ApplyOutcome.WON), env.planner.writer.retryQuarantined())
            assertEquals(
                "Far",
                env.planner.projects
                    .get("p")
                    ?.name,
            )
        }

    @Test
    fun known_remoteEntityRulesAreNotValidatedPriorityTimeZoneAndParentCycle_readNormalises() =
        runTest {
            val (t, env) = setup()
            val a = env.add("A", date = today)
            val b = env.add("B", date = today)
            val now = Hlc(t.clock.nowMs + 1000, 0, "x")
            val out =
                env.planner.writer.applyRemote(
                    listOf(
                        Change("r1", "x", now, FieldKey("item", a.id, "priority"), JsonPrimitive(7)),
                        Change("r2", "x", Hlc(now.wallMs, 1, "x"), FieldKey("item", a.id, "parentId"), JsonPrimitive(b.id)),
                        Change("r3", "x", Hlc(now.wallMs, 2, "x"), FieldKey("item", b.id, "parentId"), JsonPrimitive(a.id)),
                        Change(
                            "r4",
                            "x",
                            Hlc(now.wallMs, 3, "x"),
                            FieldKey("settings", "global", "timeZone"),
                            JsonPrimitive("Nowhere/City"),
                        ),
                    ),
                )
            // applied, not rejected (D32: keep 0.1.0 behaviour)
            assertTrue(out.all { it == ApplyOutcome.WON }, "$out")
            val items =
                env.planner.items
                    .observeAll()
                    .first()
                    .associateBy { it.id }
            assertEquals(3, items.getValue(a.id).priority, "priority 7 is clamped on read")
            // cycle broken at read time: at least one of the two is top-level
            assertTrue(items.getValue(a.id).parentId == null || items.getValue(b.id).parentId == null)
            // unknown zone falls back to the device zone
            assertEquals(TimeZone.UTC, env.planner.dayClock.zone(env.planner.settings.get()))
        }

    @Test
    fun known_R31_descendantCountFollowsTheStoredTreeThroughADeletedIntermediate_andD18() =
        runTest {
            val (t, env) = setup()
            env.planner.items.create(Item("a", ItemKind.TASK, "A"))
            env.planner.items.create(Item("b", ItemKind.TASK, "B", parentId = "a"))
            env.planner.items.create(Item("c", ItemKind.TASK, "C", parentId = "b"))
            val del = Change("del", "x", Hlc(t.clock.nowMs + 1000, 0, "x"), FieldKey("item", "b", "deleted"), JsonPrimitive(true))
            assertEquals(listOf(ApplyOutcome.WON), env.planner.writer.applyRemote(listOf(del)))
            assertNull(env.planner.items.get("b"))
            // R3-1 (deferred, D17): c is still counted under a through deleted b
            assertEquals(1, env.planner.items.descendantCount("a"))
            // D18 (deferred): c keeps its parentId pointing at the deleted b
            assertEquals(
                "b",
                env.planner.items
                    .get("c")
                    ?.parentId,
            )
        }

    @Test
    fun known_R32_remoteTombstoneStopsTheTimerAtTheTombstoneClockEvenIfThatIsInTheFuture() =
        runTest {
            val (t, env) = setup()
            env.planner.items.create(Item("i", ItemKind.TASK, "Task"))
            env.planner.timeEntries.start("t1", OccurrenceId.of("i", today), t.clock.now())
            val at = t.clock.nowMs + 10 * 60_000
            env.planner.writer.applyRemote(listOf(Change("d", "x", Hlc(at, 0, "x"), FieldKey("item", "i", "deleted"), JsonPrimitive(true))))
            val e =
                assertNotNull(
                    env.planner.db.timeEntryQueries
                        .selectById("t1")
                        .executeAsOne()
                        .toDomainOrNull(),
                )
            // known defect (D17): ended 10 minutes after "now"
            assertEquals(Instant.fromEpochMilliseconds(at), e.endedAt)
            assertTrue(e.endedAt!! > t.clock.now())
        }

    // ---------------- tombstones, duplicate-then-edit, empty days ----------------

    @Test
    fun deletedItemDisappearsFromDayAndStreaksAndEmptyDayIsEmpty() =
        runTest {
            val (_, env) = setup()
            assertTrue(
                env.planning.days
                    .day(today)
                    .isEmpty,
            )
            val a = env.add("Gone")
            env.planner.items.delete(a.id)
            assertTrue(
                env.planning.days
                    .day(today)
                    .lines
                    .none { it.item.id == a.id },
            )
            assertTrue(
                env.planning.days
                    .day(today)
                    .isEmpty,
            )
        }

    @Test
    fun deletingAParentDeletesItsSubtasksAndStopsTheirTimer() =
        runTest {
            val (t, env) = setup()
            val p = env.add("Parent")
            val c = Commands.addSubtask(env, p, "Child")
            env.planning.backlog.addToDay(c.id, today)
            val e = env.planning.days.startTimer(c.id, today)
            t.clock.nowMs += 60_000
            assertEquals(1, env.planner.items.descendantCount(p.id))
            env.planner.items.delete(p.id)
            assertNull(env.planner.items.get(c.id))
            assertEquals(
                t.clock.now(),
                env.planner.db.timeEntryQueries
                    .selectById(e.id)
                    .executeAsOne()
                    .toDomainOrNull()
                    ?.endedAt,
            )
        }

    @Test
    fun committedPersistedSortKeyKeepsDraggedOrder_A9() =
        runTest {
            val (t, env) = setup()
            val a = env.add("Test A")
            env.add("Test B")
            val c = env.add("Test C")
            env.planning.timeline.moveTo(c.id, today, 0)
            assertEquals(
                "Test C",
                env.planning.days
                    .day(today)
                    .untimed
                    .first()
                    .item.title,
            )
            // a restarted app reads the same order
            val again =
                AppEnv(
                    com.kyle.planner.data.Planner(t.driver, t.clock, {
                        TimeZone.UTC
                    }, deviceIds = { "d" }, context = kotlin.coroutines.EmptyCoroutineContext),
                )
            assertEquals(
                "Test C",
                again.planning.days
                    .day(today)
                    .untimed
                    .first()
                    .item.title,
            )
            assertNotNull(a)
        }

    @Ignore("Tester finding F-1: Hlc.toString() is not encode() as in 0.1.0 (cosmetic). Remove @Ignore when fixed.")
    @Test
    fun hlcToStringIsTheEncodedForm() {
        // 0.1.0's Hlc overrides toString() = encode(); the recovered data class does not (cosmetic, see report)
        val h = Hlc(1_798_106_400_000, 7, "dev")
        assertEquals(h.encode(), h.toString())
    }

    private suspend fun assertNoOverlap(
        env: AppEnv,
        date: LocalDate,
    ) {
        val spans =
            env.planning.days
                .day(date)
                .timed
                .filter { it.status != OccurrenceStatus.MOVED }
                .map {
                    val s = it.startDayOffset * 1440 + it.start!!.toSecondOfDay() / 60
                    s to s + maxOf(1, it.minutes ?: 0)
                }.sortedBy { it.first }
        spans.zipWithNext().forEach { (a, b) -> assertTrue(a.second <= b.first, "overlap $a $b") }
    }
}
