@file:Suppress(
    "FunctionNaming",
    "MaxLineLength",
    "LargeClass",
    "LongMethod",
    "TooManyFunctions",
    "CyclomaticComplexMethod",
    "ComplexCondition",
)

package com.kyle.planner.planning

import com.kyle.planner.data.TestPlanner
import com.kyle.planner.data.repo.toChange
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.sync.Change
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The TestClock starts at 2026-12-24T10:00Z, a Thursday. */
private val TODAY = LocalDate(2026, 12, 24)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

private const val SEEDS = 160
private const val STEPS = 70

private val DATES = (-5..5).map(::day)
private val TASKS = listOf("a", "b", "c", "sub")
private val HABITS = listOf("daily", "thu", "quota")
private val ALL = TASKS + HABITS

/**
 * Tester (T-016 round 2, D51): a MOVED line now keeps `completed_at` when it was ticked. Attacks: nothing reads such
 * a line as done, Undo move / move back give exactly the tick that was there, and replicas agree.
 */
class TesterUndoMoveTickTest {
    private class World(
        val t: TestPlanner,
    ) {
        val planner = t.planner
        val planning = Planning(t.planner)

        suspend fun seed() {
            planner.projects.create(Project("p", "Project", externalId = "x:p", sortKey = "p"))
            planner.items.create(Item("a", ItemKind.TASK, "a", projectId = "p", externalId = "x:a", sortKey = "a"))
            planner.items.create(Item("b", ItemKind.TASK, "b", projectId = "p", externalId = "x:b", sortKey = "b"))
            planner.items.create(Item("c", ItemKind.TASK, "c", sortKey = "c"))
            planner.items.create(Item("sub", ItemKind.TASK, "sub", parentId = "a", sortKey = "d"))
            listOf("daily", "thu", "quota").forEach { planner.items.create(Item(it, ItemKind.HABIT, it, sortKey = it)) }
            planner.schedules.create(Schedule("s1", "daily", Recurrence.Daily, day(-4)))
            planner.schedules.create(Schedule("s2", "thu", Recurrence.Weekdays(setOf(DayOfWeek.THURSDAY)), day(-14)))
            planner.schedules.create(Schedule("s3", "quota", Recurrence.TimesPerWeek(2), day(-10)))
        }

        fun stored(): List<Occurrence> =
            planner.db.occurrenceQueries
                .selectBetween(day(-60).toString(), day(60).toString())
                .executeAsList()
                .map { row -> runBlocking { planner.occurrences.get(row.item_id, LocalDate.parse(row.date))!! } }

        fun row(
            id: String,
            date: LocalDate,
        ): Occurrence? = stored().firstOrNull { it.itemId == id && it.date == date }

        fun tables() = listOf("occurrence", "item", "project", "schedule", "time_entry", "change_log", "field_clock").map { t.rows(it) }

        /** Everything a user can read, with `completed_at` blanked (it is the one thing the differential run changes). */
        suspend fun views(): List<String> {
            val data = PlanningStore(planner).loadAll()
            val dates = (-8..8).map(::day)
            val out = mutableListOf<Any?>()
            out.add(planning.stats.summary(day(-20), day(20)))
            out.add(planning.stats.summary(TODAY, TODAY))
            out.add(planning.stats.streaks())
            ALL.forEach { id -> dates.forEach { out.add(planning.stats.quota(id, it)) } }
            dates.forEach { out.add(planning.days.day(it)) }
            out.add(planning.calendar.range(day(-20), day(20)))
            out.add(Backlog.groups(data, TODAY))
            out.add(PlanViews.tree(data, TODAY))
            out.add(PlanViews.completionByDay(data, day(-20), day(20), TODAY))
            ALL.forEach {
                out.add(PlanViews.history(data, it, day(-20), day(20), TODAY))
                out.add(Backlog.detail(data, it, TODAY))
            }
            out.add(data.doneItemIds.sorted())
            for (done in listOf(true, false)) out += planning.importer.preview(file(done))
            return out.map { it.toString().replace(Regex("completedAt=[^,)]+"), "completedAt=_") }
        }

        fun file(done: Boolean) =
            ImportFile(
                listOf(
                    ImportProject(
                        "x:p",
                        "Project",
                        tasks = listOf(ImportTask("x:a", "a", done = done), ImportTask("x:b", "b", done = done)),
                    ),
                ),
            )

        /** The differential: the same database with `completed_at` removed from every MOVED row reads the same. */
        suspend fun assertMovedTicksAreInvisible(context: String) {
            val kept = stored().filter { it.status == OccurrenceStatus.MOVED && it.completedAt != null }
            if (kept.isEmpty()) return
            val with = views()
            t.driver.execute(null, "UPDATE occurrence SET completed_at = NULL WHERE status = 'MOVED'", 0)
            val without = views()
            kept.forEach {
                t.driver.execute(
                    null,
                    "UPDATE occurrence SET completed_at = ${it.completedAt!!.toEpochMilliseconds()} WHERE id = '${it.id}'",
                    0,
                )
            }
            assertEquals(without.size, with.size)
            without.indices.forEach { assertEquals(without[it], with[it], "$context view $it") }
        }
    }

    private fun world(name: String) = World(TestPlanner(name))

    // ------------------------------------------------------------------ random histories

    @Test
    fun randomHistoriesGiveBackExactlyTheTickAndNothingElseSeesItWhileMoved() =
        runBlocking<Unit> {
            var moves = 0
            var tickedMoves = 0
            var tickedUndos = 0
            var openUndos = 0
            var refusedUndos = 0
            var differential = 0
            var imports = 0
            for (seed in 1..SEEDS) {
                val w = world("s$seed")
                w.seed()
                val random = Random(seed)
                // what each MOVED row looked like before its move
                val before = HashMap<Pair<String, LocalDate>, Occurrence>()
                repeat(STEPS) { step ->
                    val context = "seed $seed step $step"
                    w.t.clock.nowMs += 60_000
                    // mostly aim at a line that is there, so that moves happen often
                    val aim =
                        w.stored().filter { it.status != OccurrenceStatus.MOVED && it.date in DATES }.randomOrNull(random)?.takeIf {
                            random.nextInt(4) >
                                0
                        }
                    val id = aim?.itemId ?: ALL.random(random)
                    val from = aim?.date ?: DATES.random(random)
                    val to = DATES.random(random)
                    val source =
                        w.planning.days
                            .day(from)
                            .let { p -> (p.timed + p.untimed).firstOrNull { it.item.id == id } }
                            ?.occurrence

                    fun checkRestored(date: LocalDate) {
                        val was = before.remove(id to date) ?: return
                        val now = assertNotNull(w.row(id, date), context)
                        val expected = if (was.status == OccurrenceStatus.DONE) OccurrenceStatus.DONE else OccurrenceStatus.OPEN
                        assertEquals(expected, now.status, "$context status after undo (was ${was.status})")
                        assertEquals(was.completedAt, now.completedAt, "$context completedAt after undo")
                        assertNull(now.movedTo, context)
                        assertTrue(now.pushed.isEmpty(), context)
                        if (was.status == OccurrenceStatus.DONE) tickedUndos++ else openUndos++
                    }

                    fun afterMove(result: MoveResult) {
                        if (result is MoveResult.Moved) {
                            moves++
                            val was = assertNotNull(source, context)
                            before[id to from] = was
                            val moved = w.row(id, from)!!
                            assertEquals(OccurrenceStatus.MOVED, moved.status, context)
                            assertEquals(was.completedAt, moved.completedAt, "$context MOVED keeps what was there")
                            val target = w.row(id, to)!!
                            assertEquals(OccurrenceStatus.OPEN to null, target.status to target.completedAt, "$context arrives unticked")
                            if (was.status == OccurrenceStatus.DONE) tickedMoves++
                        }
                        // moving back: from = the moved-to day, to = the original day
                        if (result is MoveResult.Undone) checkRestored(to)
                    }

                    when (random.nextInt(16)) {
                        0, 1, 2 -> {
                            val status =
                                listOf(
                                    OccurrenceStatus.DONE,
                                    OccurrenceStatus.DONE,
                                    OccurrenceStatus.OPEN,
                                    OccurrenceStatus.SKIPPED,
                                ).random(random)
                            if (w.row(id, from)?.status != OccurrenceStatus.MOVED) w.planning.days.setStatus(id, from, status)
                        }
                        3, 4, 5 -> afterMove(w.planning.days.moveToDate(id, from, to))
                        6 ->
                            if (source != null) {
                                val outcome = w.planning.calendar.drop(id, from, to, LocalTime(random.nextInt(6, 22), 0), 30)
                                if (outcome is CalendarMove.ToDay) afterMove(outcome.result)
                            }
                        7, 8, 9 -> {
                            val moved = w.stored().filter { it.status == OccurrenceStatus.MOVED }.randomOrNull(random)
                            if (moved != null) {
                                val target = w.row(moved.itemId, moved.movedTo!!)
                                val tables = w.tables()
                                val done = w.planning.days.undoMove(moved.itemId, moved.date)
                                val allowed = target == null || target.status == OccurrenceStatus.OPEN
                                // a tombstoned target row counts as absent
                                if (!done) {
                                    refusedUndos++
                                    assertTrue(!allowed || target != null, context)
                                    assertEquals(tables, w.tables(), "$context a refused undo writes nothing")
                                } else {
                                    val was = before.remove(moved.itemId to moved.date)!!
                                    val now = w.row(moved.itemId, moved.date)!!
                                    val expected = if (was.status == OccurrenceStatus.DONE) OccurrenceStatus.DONE else OccurrenceStatus.OPEN
                                    assertEquals(
                                        expected to was.completedAt,
                                        now.status to now.completedAt,
                                        "$context undo (was ${was.status})",
                                    )
                                    if (was.status == OccurrenceStatus.DONE) tickedUndos++ else openUndos++
                                }
                            }
                        }
                        10 -> if (w.row(id, from)?.status != OccurrenceStatus.MOVED) w.planning.backlog.removeFromDay(id, from)
                        11 -> if (w.row(id, from)?.status != OccurrenceStatus.MOVED) w.planning.backlog.addToDay(id, from)
                        12 -> w.planning.copy.copyDay(from, to)
                        13 -> w.planning.copy.copyOccurrence(id, from, to)
                        14 -> if (random.nextInt(3) == 0) w.planning.copy.copyWeek(from, to)
                        15 ->
                            if (random.nextInt(2) == 0) {
                                w.planning.importer.apply(w.file(random.nextBoolean()))
                                imports++
                            }
                    }
                    // a completion time is on a ticked line, or on a MOVED line that was ticked, and nowhere else
                    w.stored().forEach { o ->
                        when (o.status) {
                            OccurrenceStatus.DONE -> assertNotNull(o.completedAt, "$context $o")
                            OccurrenceStatus.OPEN, OccurrenceStatus.SKIPPED -> assertNull(o.completedAt, "$context $o")
                            OccurrenceStatus.MOVED -> assertEquals(before[o.itemId to o.date]?.completedAt, o.completedAt, "$context $o")
                        }
                    }
                    if (step % 10 == 9) {
                        w.assertMovedTicksAreInvisible(context)
                        differential++
                    }
                }
                // project delete with whatever is moved and ticked in it, then everything still reads the same
                w.planner.projects.delete("p")
                w.assertMovedTicksAreInvisible("seed $seed after project delete")
            }
            println(
                "D51 histories: moves=$moves ticked=$tickedMoves tickedUndos=$tickedUndos openUndos=$openUndos " +
                    "refused=$refusedUndos differential=$differential imports=$imports",
            )
            assertTrue(tickedMoves > 200 && tickedUndos > 100 && refusedUndos > 20, "the run must exercise ticks")
        }

    // ------------------------------------------------------------------ what is counted, before / while / after

    @Test
    fun countsStreaksQuotaAndHistoryDropWhileATickedDayIsMovedAndComeBackExactly() =
        runBlocking<Unit> {
            val w = world("counts")
            w.seed()
            val p = w.planning
            listOf(-3, -2, -1, 0).forEach { p.days.setStatus("daily", day(it), OccurrenceStatus.DONE) }
            p.days.setStatus("quota", day(-3), OccurrenceStatus.DONE)
            p.days.setStatus("quota", day(-2), OccurrenceStatus.DONE)
            p.backlog.addToDay("a", TODAY)
            p.backlog.addToDay("sub", TODAY)
            p.days.setStatus("a", TODAY, OccurrenceStatus.DONE)
            p.days.setStatus("sub", TODAY, OccurrenceStatus.DONE)
            val before = w.views()
            val streak =
                p.stats
                    .streaks()
                    .getValue("daily")
                    .count
            val done =
                p.stats
                    .summary(day(-6), TODAY)
                    .completion.done
            assertEquals(4, streak)
            assertEquals(2, p.stats.quota("quota", day(-2))!!.done)

            // a ticked habit day onto a day without the habit (before its schedule), a ticked quota day, task, subtask
            assertIs<MoveResult.Moved>(p.days.moveToDate("daily", day(-2), day(-5)))
            assertIs<MoveResult.Moved>(p.days.moveToDate("quota", day(-2), day(-11)))
            assertIs<MoveResult.Moved>(p.days.moveToDate("a", TODAY, day(4)))
            assertIs<MoveResult.Moved>(p.days.moveToDate("sub", TODAY, day(4)))

            // the moved day is neutral for the streak, and one done day fewer is counted
            assertEquals(
                3,
                p.stats
                    .streaks()
                    .getValue("daily")
                    .count,
            )
            assertEquals(
                done - 2,
                p.stats
                    .summary(day(-6), TODAY)
                    .completion.done,
                "daily and task a; quota lines are not judged",
            )
            assertEquals(1, p.stats.quota("quota", day(-3))!!.done)
            val data = PlanningStore(w.planner).loadAll()
            assertTrue("a" !in data.doneItemIds && "sub" !in data.doneItemIds)
            assertEquals(DayState.MOVED, PlanViews.history(data, "daily", day(-2), day(-2), TODAY).single().state)
            assertEquals(
                0,
                p.days
                    .day(TODAY)
                    .let { it.timed + it.untimed }
                    .count { it.item.id == "a" && it.status == OccurrenceStatus.DONE },
            )
            w.assertMovedTicksAreInvisible("while moved")

            listOf("daily" to day(-2), "quota" to day(-2), "a" to TODAY, "sub" to TODAY).forEach { (id, date) ->
                assertTrue(p.days.undoMove(id, date), id)
            }
            assertEquals(before, w.views())
        }

    @Test
    fun aChainOfMovesUndoesFromTheEndAndKeepsEachTick() =
        runBlocking<Unit> {
            val w = world("chain")
            w.seed()
            val days = w.planning.days
            w.planning.backlog.addToDay("c", day(0))
            days.setStatus("c", day(0), OccurrenceStatus.DONE)
            val first = w.row("c", day(0))!!
            days.moveToDate("c", day(0), day(1))
            w.t.clock.nowMs += 60_000
            days.setStatus("c", day(1), OccurrenceStatus.DONE)
            val second = w.row("c", day(1))!!
            days.moveToDate("c", day(1), day(2))
            assertTrue(first.completedAt != second.completedAt)

            val frozen = w.tables()
            assertEquals(false, days.undoMove("c", day(0)), "the middle is moved on")
            assertEquals(MoveResult.MovedAwayFromTarget, days.moveToDate("c", day(2), day(0)), "C back to A skips B")
            assertEquals(frozen, w.tables())

            assertTrue(days.undoMove("c", day(1)))
            assertEquals(second, w.row("c", day(1)))
            assertEquals(false, days.undoMove("c", day(0)), "B is ticked again, so A stays moved")
            days.setStatus("c", day(1), OccurrenceStatus.OPEN)
            assertEquals(MoveResult.Undone::class, days.moveToDate("c", day(1), day(0))::class)
            assertEquals(first, w.row("c", day(0)))
            assertNull(w.row("c", day(1)))
            assertNull(w.row("c", day(2)))
        }

    @Test
    fun aTickOrSkipOnTheNewDayRefusesEveryWayBackAndWritesNothing() =
        runBlocking<Unit> {
            for (touch in listOf(OccurrenceStatus.DONE, OccurrenceStatus.SKIPPED)) {
                val w = world("touched-$touch")
                w.seed()
                w.planning.backlog.addToDay("c", day(0), LocalTime(9, 0), 30)
                w.planning.days.setStatus("c", day(0), OccurrenceStatus.DONE)
                w.planning.days.moveToDate("c", day(0), day(2))
                w.planning.days.setStatus("c", day(2), touch)
                val frozen = w.tables()

                assertEquals(false, w.planning.days.undoMove("c", day(0)))
                assertEquals(MoveResult.MovedAwayFromTarget, w.planning.days.moveToDate("c", day(2), day(0)))
                val drop = w.planning.calendar.drop("c", day(2), day(0), LocalTime(11, 0), 30)
                if (touch == OccurrenceStatus.SKIPPED) {
                    assertEquals(CalendarMove.Skipped, drop)
                } else {
                    assertEquals(MoveResult.MovedAwayFromTarget, assertIs<CalendarMove.ToDay>(drop).result)
                }
                assertEquals(frozen, w.tables(), "$touch")
            }
        }

    @Test
    fun copiesFromAndOntoAMovedTickedDayCarryNoTick() =
        runBlocking<Unit> {
            val w = world("copies")
            w.seed()
            val p = w.planning
            p.backlog.addToDay("c", day(0))
            p.days.setStatus("c", day(0), OccurrenceStatus.DONE)
            p.days.moveToDate("c", day(0), day(1))
            val moved = w.row("c", day(0))!!

            assertTrue(p.copy.copyDay(day(0), day(3)).none { it.itemId == "c" }, "a moved-away line is not copied")
            assertTrue(!p.copy.copyOccurrence("c", day(0), day(3)))
            assertTrue(p.copy.copyWeek(day(0), day(7)).none { it.itemId == "c" && it.date == day(7) })
            assertTrue(!p.copy.copyOccurrence("c", day(1), day(0)), "nothing lands on the day it was moved from")
            assertEquals(moved, w.row("c", day(0)))
            w.stored().filter { it.date >= day(3) }.forEach { assertNull(it.completedAt, "$it") }
        }

    @Test
    fun projectDeleteAndARunningTimerOnAMovedTickedLine() =
        runBlocking<Unit> {
            val w = world("timer")
            w.seed()
            val p = w.planning
            p.backlog.addToDay("a", TODAY)
            p.days.setStatus("a", TODAY, OccurrenceStatus.DONE)
            p.days.startTimer("a", TODAY)
            w.t.clock.nowMs += 20 * 60_000
            p.days.moveToDate("a", TODAY, day(1))
            assertEquals(
                20,
                p.stats
                    .summary(TODAY, TODAY)
                    .minutesByItem.values
                    .single(),
            )
            assertTrue(p.days.undoMove("a", TODAY))
            assertEquals(OccurrenceStatus.DONE, w.row("a", TODAY)!!.status)
            assertEquals(
                20,
                p.stats
                    .summary(TODAY, TODAY)
                    .minutesByItem.values
                    .single(),
            )
            p.days.moveToDate("a", TODAY, day(1))
            w.planner.projects.delete("p")
            assertEquals(
                0,
                p.stats
                    .summary(TODAY, day(1))
                    .completion.done,
            )
            assertEquals(
                20,
                p.stats
                    .summary(TODAY, TODAY)
                    .minutesByItem.values
                    .single(),
            )
        }

    /** D47: the file's state ticks and unticks days; a moved-away line is neither counted nor flipped. */
    @Test
    fun importNeverFlipsOrCountsAMovedTickedLine() =
        runBlocking<Unit> {
            for (done in listOf(true, false)) {
                val w = world("import-$done")
                w.seed()
                val p = w.planning
                p.backlog.addToDay("a", day(0))
                p.days.setStatus("a", day(0), OccurrenceStatus.DONE)
                p.days.moveToDate("a", day(0), day(1))
                val moved = w.row("a", day(0))!!

                val preview = p.importer.preview(w.file(done))
                // "a" has only its new, unticked day to flip; "b" has no days
                assertEquals(if (done) 1 else 0, preview.dayTicks)
                assertEquals(0, preview.dayUnticks)
                p.importer.apply(w.file(done))
                assertEquals(moved, w.row("a", day(0)), "the MOVED row is as it was")
                assertEquals(done, "a" in PlanningStore(w.planner).loadAll().doneItemIds)
            }
        }

    // ------------------------------------------------------------------ rows written by the shipped version

    @Test
    fun aMovedRowWithoutACompletionTimeReopensAsOpen() =
        runBlocking<Unit> {
            val w = world("old")
            w.seed()
            w.planning.backlog.addToDay("c", day(0))
            w.planning.days.setStatus("c", day(0), OccurrenceStatus.DONE)
            w.planning.days.moveToDate("c", day(0), day(1))
            // exactly what 0.1.1 stored: MOVED with the completion time cleared
            w.t.driver.execute(null, "UPDATE occurrence SET completed_at = NULL WHERE status = 'MOVED'", 0)
            assertTrue(w.planning.days.undoMove("c", day(0)))
            val back = w.row("c", day(0))!!
            assertEquals(OccurrenceStatus.OPEN to null, back.status to back.completedAt)
        }

    // ------------------------------------------------------------------ a second replica

    private fun World.log(): List<Change> =
        planner.db.changeLogQueries
            .selectAll()
            .executeAsList()
            .map { it.toChange() }

    private fun World.entityTables() = listOf("occurrence", "item", "project", "schedule", "time_entry").map { t.rows(it) }

    @Test
    fun aSecondReplicaGetsTheKeptTickInAnyOrderAndUndoesItThere() =
        runBlocking<Unit> {
            for (seed in 1..40) {
                val a = world("A$seed")
                a.seed()
                a.planning.backlog.addToDay("c", day(0), LocalTime(9, 0), 30)
                a.t.clock.nowMs += 1_000
                a.planning.days.setStatus("c", day(0), OccurrenceStatus.DONE)
                a.t.clock.nowMs += 1_000
                a.planning.days.moveToDate("c", day(0), day(1))
                val b = world("B$seed")
                val changes = a.log()
                b.planner.writer.applyRemote((changes + changes.take(7)).shuffled(Random(seed)))
                assertEquals(a.entityTables(), b.entityTables(), "seed $seed")

                b.t.clock.nowMs = a.t.clock.nowMs + 5_000
                assertTrue(b.planning.days.undoMove("c", day(0)))
                assertEquals(OccurrenceStatus.DONE, b.row("c", day(0))!!.status)
                a.planner.writer.applyRemote(b.log().shuffled(Random(-seed)))
                assertEquals(b.entityTables(), a.entityTables(), "seed $seed after undo")
                assertEquals(
                    1,
                    a.planning.stats
                        .summary(day(0), day(0))
                        .completion.done,
                )
            }
        }

    @Test
    fun concurrentTickUntickMoveAndUndoOnTwoReplicasConverge() =
        runBlocking<Unit> {
            var anomalies = 0
            for (seed in 1..300) {
                val random = Random(seed)
                val a = world("A$seed")
                a.seed()
                a.planning.backlog.addToDay("c", day(0))
                if (random.nextBoolean()) a.planning.days.setStatus("c", day(0), OccurrenceStatus.DONE)
                val b = world("B$seed")
                b.planner.writer.applyRemote(a.log())
                repeat(8) {
                    val w = if (random.nextBoolean()) a else b
                    w.t.clock.nowMs += random.nextLong(1, 10_000)
                    val row = w.row("c", day(0))
                    val movedAway = row?.status == OccurrenceStatus.MOVED
                    when (random.nextInt(5)) {
                        0 -> if (!movedAway) w.planning.days.setStatus("c", day(0), OccurrenceStatus.DONE)
                        1 -> if (!movedAway) w.planning.days.setStatus("c", day(0), OccurrenceStatus.OPEN)
                        2 -> if (!movedAway) w.planning.days.setStatus("c", day(0), OccurrenceStatus.SKIPPED)
                        3 -> w.planning.days.moveToDate("c", day(0), day(1))
                        4 -> if (movedAway) w.planning.days.undoMove("c", day(0))
                    }
                }
                val fromA = a.log()
                val fromB = b.log()
                a.planner.writer.applyRemote(fromB.shuffled(random))
                b.planner.writer.applyRemote(fromA.shuffled(random))
                assertEquals(a.entityTables(), b.entityTables(), "seed $seed")
                val row = a.row("c", day(0))
                if (row != null &&
                    row.completedAt != null &&
                    row.status != OccurrenceStatus.DONE &&
                    row.status != OccurrenceStatus.MOVED
                ) {
                    anomalies++
                }
            }
            println("D51 concurrent: OPEN/SKIPPED rows left with a completion time after merge = $anomalies of 300")
        }
}
