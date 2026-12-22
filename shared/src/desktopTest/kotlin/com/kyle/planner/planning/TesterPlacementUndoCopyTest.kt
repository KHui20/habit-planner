@file:Suppress("MaxLineLength", "LargeClass", "LongMethod", "FunctionNaming", "CyclomaticComplexMethod", "TooGenericExceptionThrown")

package com.kyle.planner.planning

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The TestClock starts at 2026-12-24T10:00Z, a Thursday. */
private val TODAY = LocalDate(2026, 12, 24)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

private fun t(
    h: Int,
    m: Int = 0,
) = LocalTime(h, m)

/** A driver that fails the [failAt]-th data-changing statement, to prove a multi-row write is all or nothing. */
private class FailingDriver(
    private val real: SqlDriver,
) : SqlDriver by real {
    var writes = 0
    var failAt = 0

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        val word = sql.trimStart().takeWhile { it.isLetter() }.uppercase()
        if (word in setOf("INSERT", "UPDATE", "DELETE", "REPLACE")) {
            writes++
            check(writes != failAt) { "injected failure at write $failAt" }
        }
        return real.execute(identifier, sql, parameters, binders)
    }
}

/**
 * Tester (T-020): placement ("+1 day", D15), MOVED lines, Undo move, snooze and copy rules
 * (behaviour-rules sections 2, 4, 5, 6; decisions D9, D11, D15, D34), through the public services.
 */
class TesterPlacementUndoCopyTest {
    private suspend fun TestPlanner.task(
        id: String,
        kind: ItemKind = ItemKind.TASK,
    ) = planner.items.create(Item(id, kind, "Item $id", sortKey = id))

    private val TestPlanner.planning get() = Planning(planner)

    private suspend fun TestPlanner.add(
        id: String,
        date: LocalDate,
        start: LocalTime? = null,
        minutes: Int? = null,
    ) {
        if (planner.items.get(id) == null) task(id)
        assertNotNull(planning.backlog.addToDay(id, date, start, minutes))
    }

    private suspend fun TestPlanner.lines(date: LocalDate) = planning.days.day(date).let { it.timed + it.untimed }

    private suspend fun TestPlanner.line(
        id: String,
        date: LocalDate,
    ) = lines(date).firstOrNull { it.item.id == id }

    /** What the user can see of a day, without bookkeeping columns. */
    private suspend fun TestPlanner.shown(date: LocalDate): Map<String, List<Any?>> =
        lines(date).associate {
            val o = it.occurrence
            it.item.id to listOf(o.status, o.movedTo, o.plannedStart, o.startDayOffset, o.plannedMinutes, o.pushed)
        }

    private fun TestPlanner.snapshot() = listOf("occurrence", "time_entry", "change_log", "field_clock", "schedule").map { rows(it) }

    private suspend fun TestPlanner.assertNoOverlap(
        date: LocalDate,
        context: String = "",
    ) {
        val spans =
            lines(date)
                .filter { it.start != null && it.status != OccurrenceStatus.MOVED }
                .map {
                    val from = it.startDayOffset * 1440 + it.start!!.toSecondOfDay() / 60
                    Triple(it.item.id, from, from + maxOf(1, it.minutes ?: 0))
                }.sortedBy { it.second }
        spans.zipWithNext().forEach { (a, b) -> assertTrue(a.third <= b.second, "overlap on $date $a $b $context") }
    }

    /** "late" 23:30-00:30 and "x" pushed after it: x shows 00:30 "+1 day" on [date]. */
    private suspend fun TestPlanner.lineOnNextDay(date: LocalDate) {
        add("late", date, t(23, 30), 60)
        add("x", date, t(23, 45), 15)
        assertPlusOne("x", date)
    }

    private suspend fun TestPlanner.assertPlusOne(
        id: String,
        date: LocalDate,
        at: LocalTime = t(0, 30),
    ) {
        val line = assertNotNull(line(id, date), "$id on $date")
        assertEquals(at to 1, line.start to line.startDayOffset, "$id on $date")
    }

    // ---------------- "+1 day" survives every placement path ----------------

    private fun path(
        target: LocalDate,
        action: suspend Planning.() -> Unit,
    ): suspend TestPlanner.() -> LocalDate =
        {
            planning.action()
            target
        }

    @Test
    fun plusOneDayLinesKeepTheFlagOnSnoozeMoveCopyDayCopyWeekCopyItemAndUndo() =
        runTest {
            val paths: List<Pair<String, suspend TestPlanner.() -> LocalDate>> =
                listOf(
                    "snooze" to path(day(1)) { days.moveToTomorrow("x", TODAY) },
                    "move to date" to path(day(12)) { days.moveToDate("x", TODAY, day(12)) },
                    "copy item" to path(day(2)) { copy.copyOccurrence("x", TODAY, day(2)) },
                    "copy day" to path(day(3)) { copy.copyDay(TODAY, day(3)) },
                    "copy week" to path(day(7)) { copy.copyWeek(TODAY, day(7)) },
                    "move to a cascade-off day" to
                        path(day(4)) {
                            timeline.setCascade(day(4), false)
                            days.moveToDate("x", TODAY, day(4))
                        },
                )
            for ((name, path) in paths) {
                val t = TestPlanner("d")
                t.lineOnNextDay(TODAY)
                val target = t.path()
                val line = assertNotNull(t.line("x", target), name)
                assertEquals(t(0, 30) to 1, line.start to line.startDayOffset, name)
                t.driver.close()
            }
            val t = TestPlanner("d")
            t.lineOnNextDay(TODAY)
            t.planning.days.moveToTomorrow("x", TODAY)
            assertTrue(t.planning.days.undoMove("x", TODAY))
            t.assertPlusOne("x", TODAY)
            t.driver.close()
        }

    @Test
    fun movingAMissedPlusOneDayLineToTodayKeepsTheFlag() =
        runTest {
            val t = TestPlanner("d")
            t.lineOnNextDay(day(-3))
            val missed =
                t.planning.days
                    .day(TODAY)
                    .missed
                    .map { it.item.id }
            assertTrue("x" in missed, "$missed")
            t.planning.days.moveToDate("x", day(-3), TODAY)
            t.assertPlusOne("x", TODAY)
            t.driver.close()
        }

    @Test
    fun aPlusOneDayLineLandingOnAnOccupiedSlotIsPushedFurtherNotWrappedToTheMorning() =
        runTest {
            val t = TestPlanner("d")
            t.lineOnNextDay(TODAY)
            t.add("busy", day(1), t(23, 0), 120) // ends 01:00 next morning
            t.planning.days.moveToTomorrow("x", TODAY)
            t.assertPlusOne("x", day(1), t(1, 0))
            t.assertNoOverlap(day(1))
            t.driver.close()
        }

    @Test
    fun withATwoOclockDayStartTheSmallHoursAreTheSameDayNotPlusOne() =
        runTest {
            val t = TestPlanner("d")
            t.planner.settings.update { it.copy(dayStart = t(2)) }
            t.add("a", TODAY, t(1, 0), 45) // 01:00 is near the END of a 02:00 day
            t.add("b", TODAY, t(1, 15), 30)
            assertEquals(
                listOf("a" to 0, "b" to 0),
                t.lines(TODAY).map { it.item.id to it.startDayOffset },
            )
            assertEquals(t(1, 45), t.line("b", TODAY)!!.start)
            t.add("c", TODAY, t(1, 50), 30) // runs from 02:15 = past the end of this logical day
            assertEquals(t(2, 15) to 1, t.line("c", TODAY)!!.let { it.start to it.startDayOffset })
            assertEquals(listOf("a", "b", "c"), t.lines(TODAY).map { it.item.id }, "order kept, never wrapped to the morning")
            t.driver.close()
        }

    // ---------------- a MOVED line refuses every write except Undo move ----------------

    @Test
    fun aMovedLineRefusesEveryWritePathAndOnlyUndoMoveReopensIt() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            t.add("m", TODAY, t(9), 30)
            t.add("other", TODAY, t(12), 30)
            p.days.moveToTomorrow("m", TODAY)
            val moved = t.line("m", TODAY)!!.occurrence

            val refusals: List<Pair<String, suspend () -> Any?>> =
                listOf(
                    "tick" to suspend { p.days.setStatus("m", TODAY, OccurrenceStatus.DONE) },
                    "skip" to suspend { p.days.setStatus("m", TODAY, OccurrenceStatus.SKIPPED) },
                    "untick" to suspend { p.days.setStatus("m", TODAY, OccurrenceStatus.OPEN) },
                    "start timer" to suspend { p.days.startTimer("m", TODAY) },
                    "log time" to suspend { p.timeLog.logTime("m", TODAY, 5) },
                    "set time" to suspend { p.timeline.setTimeFrame("m", TODAY, t(14), 10) },
                    "clear time" to suspend { p.timeline.setTimeFrame("m", TODAY, null, null) },
                    "resize" to suspend { p.timeline.resize("m", TODAY, 90) },
                    "drag" to suspend { p.timeline.moveTo("m", TODAY, 1) },
                    "add to same day" to suspend { p.backlog.addToDay("m", TODAY) },
                    "add with a time" to suspend { p.backlog.addToDay("m", TODAY, t(15), 5) },
                )
            val before = t.snapshot()
            for ((name, write) in refusals) {
                assertFailsWith<IllegalStateException>(name) { write() }
                assertEquals(before, t.snapshot(), "$name wrote something")
            }
            // paths that answer "nothing to do" instead of throwing
            assertEquals(false, p.backlog.removeFromDay("m", TODAY))
            assertEquals(MoveResult.NotOnSourceDay, p.days.moveToTomorrow("m", TODAY))
            assertEquals(MoveResult.NotOnSourceDay, p.days.moveToDate("m", TODAY, day(5)))
            assertEquals(false, p.copy.copyOccurrence("m", TODAY, day(5)))
            assertEquals(before, t.snapshot())
            // writes aimed at the day as a whole leave the MOVED line alone
            p.timeline.resize("other", TODAY, 240)
            p.copy.copyDay(day(1), TODAY)
            p.copy.copyWeek(day(7), TODAY)
            assertEquals(moved, t.line("m", TODAY)!!.occurrence)

            assertTrue(p.days.undoMove("m", TODAY))
            val back = t.line("m", TODAY)!!
            assertEquals(OccurrenceStatus.OPEN, back.status)
            assertEquals(t(9) to 30, back.start to back.minutes)
            assertNull(t.line("m", day(1)))
            t.driver.close()
        }

    // ---------------- Undo move ----------------

    private suspend fun TestPlanner.randomDay(
        date: LocalDate,
        prefix: String,
        random: Random,
    ) {
        var cursor = random.nextInt(8 * 60, 11 * 60)
        repeat(random.nextInt(1, 5)) { i ->
            val minutes = random.nextInt(5, 90)
            add("$prefix$i", date, t(cursor / 60, cursor % 60), minutes)
            cursor += minutes + if (random.nextBoolean()) 0 else random.nextInt(1, 60)
        }
    }

    /** "x" goes onto the source day, then both days are filled; returns after the move to day 1. */
    private suspend fun TestPlanner.arrangeMove(random: Random) {
        randomDay(TODAY, "s", random)
        randomDay(day(1), "p", random)
        // overlapping the target day's lines so that the move really pushes them
        val at = random.nextInt(7 * 60, 13 * 60)
        add("x", TODAY, t(at / 60, at % 60), random.nextInt(5, 120))
    }

    @Test
    fun withNoEditsAfterTheMoveUndoRestoresBothDaysExactly() =
        runTest {
            var pushedSomething = 0
            repeat(300) { seed ->
                val t = TestPlanner("d")
                t.arrangeMove(Random(seed))
                val source = t.shown(TODAY)
                val target = t.shown(day(1))
                assertTrue(t.planning.days.moveToTomorrow("x", TODAY) is MoveResult.Moved, "seed $seed")
                if (t
                        .line("x", TODAY)!!
                        .occurrence.pushed
                        .isNotEmpty()
                ) {
                    pushedSomething++
                }
                t.assertNoOverlap(day(1), "seed $seed")
                assertTrue(t.planning.days.undoMove("x", TODAY), "seed $seed")
                assertEquals(source, t.shown(TODAY), "seed $seed")
                assertEquals(target, t.shown(day(1)), "seed $seed")
                t.driver.close()
            }
            assertTrue(pushedSomething > 50, "the property must exercise pushed lines: $pushedSomething")
        }

    @Test
    fun undoAfterLaterEditsNeverOverlapsNeverMovesLaterAdditionsAndLeavesEditedLines() =
        runTest {
            repeat(300) { seed ->
                val random = Random(10_000 + seed)
                val t = TestPlanner("d")
                t.arrangeMove(random)
                t.planning.days.moveToTomorrow("x", TODAY)
                val pushed =
                    t
                        .line("x", TODAY)!!
                        .occurrence.pushed
                        .map { it.itemId }
                // the user keeps working on the target day
                val added = mutableListOf<String>()
                val edited = mutableSetOf<String>()
                repeat(random.nextInt(1, 6)) { i ->
                    val others = t.lines(day(1)).filter { it.item.id != "x" && it.start != null }
                    when (random.nextInt(4)) {
                        0 -> {
                            val at = random.nextInt(7 * 60, 15 * 60)
                            t.add("n$i", day(1), t(at / 60, at % 60), random.nextInt(5, 60))
                            added += "n$i"
                        }
                        1 ->
                            others.randomOrNull(random)?.let {
                                t.planning.timeline.resize(it.item.id, day(1), (it.minutes ?: 0) + 7)
                                edited += it.item.id
                            }
                        2 -> others.randomOrNull(random)?.let { t.planning.backlog.removeFromDay(it.item.id, day(1)) }
                        else -> {
                            val at = random.nextInt(7 * 60, 15 * 60)
                            t.planning.timeline.setTimeFrame("x", day(1), t(at / 60, at % 60), 15)
                        }
                    }
                }
                val before = t.shown(day(1))
                assertTrue(t.planning.days.undoMove("x", TODAY), "seed $seed")
                val after = t.shown(day(1))
                assertNull(after["x"], "seed $seed")
                t.assertNoOverlap(day(1), "seed $seed")
                t.assertNoOverlap(TODAY, "seed $seed")
                for (id in added) assertEquals(before[id], after[id], "added line $id moved (seed $seed)")
                for (id in before.keys - pushed.toSet() - "x") assertEquals(before[id], after[id], "unpushed $id (seed $seed)")
                for ((id, frame) in after) {
                    // settle: never later than where it was just before the Undo
                    val was = before.getValue(id)
                    val minute = { f: List<Any?> -> (f[2] as LocalTime?)?.let { it.toSecondOfDay() / 60 + (f[3] as Int) * 1440 } }
                    if (minute(frame) != null) assertTrue(minute(frame)!! <= minute(was)!!, "$id went later (seed $seed)")
                }
                t.driver.close()
            }
        }

    @Test
    fun aPushedLineWhoseLengthOrStartWasEditedStaysWhereTheUserPutIt() =
        runTest {
            for (edit in listOf("length", "start")) {
                val t = TestPlanner("d")
                t.add("a", day(1), t(9), 30)
                t.add("x", TODAY, t(8, 45), 30)
                t.planning.days.moveToTomorrow("x", TODAY)
                assertEquals(t(9, 15), t.line("a", day(1))!!.start)
                if (edit == "length") {
                    t.planning.timeline.resize("a", day(1), 45)
                } else {
                    t.planning.timeline.setTimeFrame("a", day(1), t(11), 30)
                }
                val kept = t.line("a", day(1))!!.start
                assertTrue(t.planning.days.undoMove("x", TODAY))
                assertEquals(kept, t.line("a", day(1))!!.start, edit)
                t.driver.close()
            }
        }

    @Test
    fun undoIsRefusedOnceTheMovedLineWasTickedOrSkippedAndSoIsMovingItBack() =
        runTest {
            for (status in listOf(OccurrenceStatus.DONE, OccurrenceStatus.SKIPPED)) {
                val t = TestPlanner("d")
                t.add("x", TODAY, t(9), 30)
                t.planning.days.moveToTomorrow("x", TODAY)
                t.planning.days.setStatus("x", day(1), status)
                val before = t.snapshot()
                assertEquals(false, t.planning.days.undoMove("x", TODAY), "$status")
                assertEquals(MoveResult.MovedAwayFromTarget, t.planning.days.moveToDate("x", day(1), TODAY), "$status")
                assertEquals(before, t.snapshot())
                t.driver.close()
            }
        }

    // ---------------- random edits: the invariants of sections 3, 4 and 5 hold after every step ----------------

    @Test
    fun randomPlanningKeepsMovedLinesFrozenOneTimerAtMostAndNoOverlaps() =
        runTest {
            val dates = listOf(TODAY, day(1), day(2), day(7))
            var moves = 0
            var undos = 0
            var refusals = 0
            repeat(100) { seed ->
                val random = Random(20261222 + seed)
                val t = TestPlanner("d")
                val p = t.planning
                repeat(5) { t.task("i$it") }
                repeat(60) { step ->
                    val context = "seed $seed step $step"
                    t.clock.nowMs += random.nextLong(1_000, 120_000)
                    val existing = dates.flatMap { d -> t.lines(d) }
                    val frozen =
                        existing
                            .filter { it.status == OccurrenceStatus.MOVED }
                            .associate { (it.item.id to it.occurrence.date) to it.occurrence }
                    val op = random.nextInt(13)
                    // mostly aim at a line that is really there; Undo mostly at a MOVED one
                    val aimed = if (op == 5) frozen.keys.toList() else existing.map { it.item.id to it.occurrence.date }
                    val (id, date) =
                        aimed.takeIf { it.isNotEmpty() && random.nextInt(4) > 0 }?.random(random)
                            ?: ("i${random.nextInt(5)}" to dates.random(random))
                    val other = dates.random(random)
                    var undone: Pair<String, LocalDate>? = null
                    val before = t.changeCount()
                    try {
                        when (op) {
                            0 -> p.backlog.addToDay(id, date)
                            1 -> p.backlog.addToDay(id, date, t(random.nextInt(8, 14), random.nextInt(4) * 15), random.nextInt(1, 90))
                            2 -> p.backlog.removeFromDay(id, date)
                            3 -> p.days.setStatus(id, date, OccurrenceStatus.entries.filter { it != OccurrenceStatus.MOVED }.random(random))
                            4 ->
                                when (p.days.moveToDate(id, date, other)) {
                                    is MoveResult.Moved -> moves++
                                    is MoveResult.Undone -> undone = id to other
                                    else -> Unit
                                }
                            5 -> if (p.days.undoMove(id, date)) undone = id to date
                            6 -> p.copy.copyDay(date, other)
                            7 -> p.copy.copyWeek(date, other)
                            8 ->
                                if (t.line(id, date) != null) {
                                    p.timeline.setTimeFrame(
                                        id,
                                        date,
                                        t(random.nextInt(8, 14), random.nextInt(4) * 15),
                                        random.nextInt(1, 90),
                                    )
                                }
                            9 -> t.line(id, date)?.let { p.timeline.moveTo(id, date, random.nextInt(0, 4)) }
                            10 -> p.days.startTimer(id, date)
                            11 -> p.timeLog.logTime(id, date, random.nextInt(1, 30))
                            else ->
                                t.planner.timeEntries
                                    .observeRunning()
                                    .first()
                                    .firstOrNull()
                                    ?.let { p.days.stopTimer(it.id) }
                        }
                    } catch (refused: IllegalStateException) {
                        assertTrue(refused.message.orEmpty().startsWith("This was moved to"), "$context: ${refused.message}")
                        assertEquals(before, t.changeCount(), "$context: a refused write changed rows")
                        refusals++
                    }
                    if (undone != null) undos++
                    val now =
                        dates
                            .flatMap { d -> t.lines(d) }
                            .associate { (it.item.id to it.occurrence.date) to it.occurrence }
                    for ((key, old) in frozen) {
                        if (key != undone) assertEquals(old, now[key], "$context: MOVED line $key changed")
                    }
                    val running =
                        t.planner.timeEntries
                            .observeRunning()
                            .first()
                    assertTrue(running.size <= 1, "$context: $running")
                    val movedIds = now.values.filter { it.status == OccurrenceStatus.MOVED }.map { it.id }
                    assertTrue(running.none { it.occurrenceId in movedIds }, "$context: timer on a MOVED line")
                    assertTrue(now.values.filter { it.status == OccurrenceStatus.MOVED }.all { it.movedTo != null }, context)
                    dates.forEach { t.assertNoOverlap(it, context) }
                }
                t.driver.close()
            }
            assertTrue(moves > 100 && undos > 20 && refusals > 20, "moves $moves, undos $undos, refusals $refusals")
        }

    private fun TestPlanner.changeCount(): Long =
        driver
            .executeQuery(null, "SELECT count(*) FROM change_log", { c ->
                c.next()
                QueryResult.Value(c.getLong(0)!!)
            }, 0)
            .value

    // ---------------- "same transaction" (sections 2 and 3) ----------------

    @Test
    fun aMoveWithARunningTimerAndPushedLinesIsOneTransaction() =
        runTest {
            val driver = FailingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) })
            var n = 0
            val planner =
                Planner(
                    driver,
                    TestClock(1_798_106_400_000),
                    { TimeZone.UTC },
                    ids = { "d-${++n}" },
                    deviceIds = { "d" },
                    context = EmptyCoroutineContext,
                )
            val p = Planning(planner)
            listOf("x", "a", "b").forEach { planner.items.create(Item(it, ItemKind.TASK, it)) }
            p.backlog.addToDay("a", day(1), t(9), 30)
            p.backlog.addToDay("b", day(1), t(9, 30), 30)
            p.backlog.addToDay("x", TODAY, t(9), 45)
            p.days.startTimer("x", TODAY)

            fun tables() =
                listOf("occurrence", "time_entry", "change_log", "field_clock", "meta").map { table ->
                    driver
                        .executeQuery(null, "SELECT * FROM $table ORDER BY 1, 2", { cursor ->
                            val rows = mutableListOf<List<String?>>()
                            while (cursor.next().value) rows += (0 until columns(driver, table)).map { cursor.getString(it) }
                            QueryResult.Value(rows)
                        }, 0)
                        .value
                }
            val before = tables()
            var failures = 0
            for (k in 1..500) {
                driver.writes = 0
                driver.failAt = k
                val result = runCatching { p.days.moveToTomorrow("x", TODAY) }
                if (result.isSuccess) break
                assertEquals("injected failure at write $k", result.exceptionOrNull()?.message)
                assertEquals(before, tables(), "a failure at write $k left something behind")
                failures++
            }
            assertTrue(failures > 10, "the move writes several rows: $failures")
            driver.failAt = 0
            assertNull(
                planner.db.timeEntryQueries
                    .selectLive()
                    .executeAsList()
                    .singleOrNull { it.ended_at == null },
            )
            driver.close()
        }

    private fun columns(
        driver: SqlDriver,
        table: String,
    ): Int =
        driver
            .executeQuery(null, "SELECT count(*) FROM pragma_table_info('$table')", { c ->
                c.next()
                QueryResult.Value(c.getLong(0)!!.toInt())
            }, 0)
            .value

    @Test
    fun aTickWritesStatusAndCompletedAtInOneTransaction() =
        runTest {
            val driver = FailingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) })
            val planner =
                Planner(driver, TestClock(1_798_106_400_000), { TimeZone.UTC }, deviceIds = { "d" }, context = EmptyCoroutineContext)
            val p = Planning(planner)
            planner.items.create(Item("x", ItemKind.TASK, "x"))
            p.backlog.addToDay("x", TODAY)
            var failures = 0
            for (k in 1..100) {
                driver.writes = 0
                driver.failAt = k
                if (runCatching { p.days.setStatus("x", TODAY, OccurrenceStatus.DONE) }.isSuccess) break
                val row = planner.occurrences.get("x", TODAY)!!
                assertEquals(OccurrenceStatus.OPEN to null, row.status to row.completedAt, "after a failure at write $k")
                failures++
            }
            assertTrue(failures >= 2, "status and completed_at are separate change rows: $failures")
            val done = planner.occurrences.get("x", TODAY)!!
            assertEquals(OccurrenceStatus.DONE, done.status)
            assertNotNull(done.completedAt)
            driver.close()
        }

    // ---------------- copy (section 6, D34) ----------------

    @Test
    fun d34_copiesKeepStartLengthAndDayOffsetAndDropStatusCompletionAndLoggedTime() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            t.add("timed", TODAY, t(9, 15), 25)
            t.add("late", TODAY, t(23, 30), 60)
            t.add("next", TODAY, t(23, 40), 10)
            t.add("open", TODAY)
            p.days.setStatus("timed", TODAY, OccurrenceStatus.DONE)
            p.days.setStatus("open", TODAY, OccurrenceStatus.SKIPPED)
            p.timeLog.logTime("timed", TODAY, 12)
            p.days.startTimer("late", TODAY)
            val source = t.shown(TODAY)

            for ((path, target, copy) in listOf<Triple<String, LocalDate, suspend () -> Unit>>(
                Triple(
                    "item",
                    day(1),
                    suspend { listOf("timed", "late", "next", "open").forEach { p.copy.copyOccurrence(it, TODAY, day(1)) } },
                ),
                Triple("day", day(2), suspend { p.copy.copyDay(TODAY, day(2)) }),
                Triple("week", day(7), suspend { p.copy.copyWeek(TODAY, day(7)) }),
            )) {
                copy()
                val lines = t.lines(target).associateBy { it.item.id }
                assertEquals(setOf("timed", "late", "next", "open"), lines.keys, path)
                for ((id, line) in lines) {
                    val o = line.occurrence
                    val from = source.getValue(id)
                    assertEquals(listOf(from[2], from[3], from[4]), listOf(o.plannedStart, o.startDayOffset, o.plannedMinutes), "$path $id")
                    assertEquals(OccurrenceStatus.OPEN, o.status, "$path $id")
                    assertNull(o.completedAt, "$path $id")
                    assertNull(o.movedTo)
                    assertEquals(emptyList(), o.pushed)
                    assertEquals(0.minutes, line.timer.total, "$path $id copied logged time")
                    assertNull(line.timer.runningEntryId)
                }
            }
            assertEquals(source, t.shown(TODAY), "copying never changes the original")
            t.driver.close()
        }

    @Test
    fun editingACopyNeverChangesTheOriginalAndCopyingTwiceAddsNothing() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            t.add("a", TODAY, t(9), 30)
            p.copy.copyDay(TODAY, day(1))
            val original = t.line("a", TODAY)!!.occurrence
            p.timeline.setTimeFrame("a", day(1), t(15), 90)
            p.days.setStatus("a", day(1), OccurrenceStatus.DONE)
            assertEquals(original, t.line("a", TODAY)!!.occurrence)
            val before = t.snapshot()
            assertEquals(emptyList(), p.copy.copyDay(TODAY, day(1)))
            assertEquals(false, p.copy.copyOccurrence("a", TODAY, day(1)))
            assertEquals(emptyList(), p.copy.copyDay(TODAY, TODAY), "onto itself")
            assertEquals(before, t.snapshot())
            t.driver.close()
        }

    @Test
    fun aDailyHabitLandsOnlyOnceOnADayItIsAlreadyScheduledFor() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            t.task("h", ItemKind.HABIT)
            t.planner.schedules.create(Schedule("s", "h", Recurrence.Daily, TODAY))
            p.days.setStatus("h", TODAY, OccurrenceStatus.DONE)
            p.copy.copyDay(TODAY, day(1))
            p.copy.copyWeek(TODAY, day(7))
            p.backlog.addToDay("h", day(1))
            for (d in listOf(day(1), day(7))) {
                assertEquals(1, t.lines(d).count { it.item.id == "h" }, "$d")
                assertEquals(OccurrenceStatus.OPEN, t.line("h", d)!!.status)
            }
            t.driver.close()
        }

    @Test
    fun copyWeekKeepsEveryWeekdayAcrossTheYearEndAndSkipsEmptyDays() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            val monday = LocalDate(2026, 12, 28) // ISO week 2026-W53, ends Sunday 2027-01-03
            listOf(0, 3, 4, 6).forEach { t.add("w$it", monday.plus(it, DateTimeUnit.DAY)) }
            // any date of the week names the week
            p.copy.copyWeek(monday.plus(3, DateTimeUnit.DAY), LocalDate(2027, 1, 10))
            val target = LocalDate(2027, 1, 4)
            for (i in 0..6) {
                val expected = if (i in listOf(0, 3, 4, 6)) listOf("w$i") else emptyList()
                assertEquals(expected, t.lines(target.plus(i, DateTimeUnit.DAY)).map { it.item.id }, "weekday $i")
            }
            assertEquals(emptyList(), p.copy.copyWeek(LocalDate(2027, 3, 1), LocalDate(2027, 3, 8)), "an empty week copies nothing")
            assertEquals(emptyList(), p.copy.copyDay(LocalDate(2027, 3, 1), LocalDate(2027, 3, 8)), "an empty day copies nothing")
            t.driver.close()
        }

    @Test
    fun aCopyIntoAnOccupiedSlotIsPlacedByTheCascadeAndSkipsItemsMovedAwayThere() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            t.add("a", TODAY, t(9), 60)
            t.add("gone", TODAY, t(11), 30)
            t.add("gone", day(1), t(9), 30)
            p.days.moveToDate("gone", day(1), day(5))
            t.add("busy", day(1), t(8, 30), 60)
            val moved = t.line("gone", day(1))!!.occurrence
            p.copy.copyDay(TODAY, day(1))
            assertEquals(t(9, 30), t.line("a", day(1))!!.start)
            assertEquals(moved, t.line("gone", day(1))!!.occurrence)
            t.assertNoOverlap(day(1))
            t.driver.close()
        }
}
