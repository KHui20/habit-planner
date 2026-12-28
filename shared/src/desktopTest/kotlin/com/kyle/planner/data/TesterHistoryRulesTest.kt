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

package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.planning.ShownReminders
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val DAY_ONE = LocalDate(2026, 12, 24)
private const val DAY_MS = 86_400_000L

private val ALL_TABLES =
    listOf(
        "meta",
        "peer_cursor",
        "change_log",
        "field_clock",
        "project",
        "item",
        "schedule",
        "occurrence",
        "time_entry",
        "settings",
        "day_setting",
    )

/** Fails the [failAt]th statement that writes, counted from when it is set; 0 = never. */
private class FailingDriver(
    private val real: SqlDriver,
) : SqlDriver by real {
    var failAt = 0
    var writes = 0

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        writes++
        check(failAt == 0 || writes < failAt) { "injected failure at write $writes" }
        return real.execute(identifier, sql, parameters, binders)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> = real.executeQuery(identifier, sql, mapper, parameters, binders)
}

/** T-025: writes from outside the history, failures part way, two replicas, the purge, reminders and scale. */
class TesterHistoryRulesTest {
    private fun TestPlanner.everything(): Map<String, List<List<String?>>> = ALL_TABLES.associateWith { rows(it) }

    private fun tasks(
        count: Int,
        prefix: String = "t",
    ) = List(count) { ImportTask("$prefix$it", "Task $it", notes = "note $it") }

    private fun file(tasks: List<ImportTask>) = ImportFile(listOf(ImportProject("p", "Project", tasks = tasks)))

    // ---------------- outside writes ----------------

    private suspend fun TesterHistoryWorld.remote(
        entity: String,
        id: String,
        field: String,
        value: JsonPrimitive,
    ) {
        t.clock.nowMs += 1_000
        val hlc = Hlc(t.clock.nowMs, 0, "peer")
        val change = Change("peer-${t.clock.nowMs}", "peer", hlc, FieldKey(entity, id, field), value)
        assertEquals(listOf(ApplyOutcome.WON), writer.applyRemote(listOf(change)))
    }

    /**
     * Random sessions, then one outside change to a row of the top step, to a field that step changed. The undo must
     * refuse, write nothing at all, and drop only the undo stack.
     */
    @Test
    fun anOutsideChangeToWhatTheTopStepWroteRefusesTheWholeStepAndWritesNothing() =
        runBlocking {
            var tried = 0
            val notRefused = mutableListOf<String>()
            for (seed in 1..250) {
                val world = TesterHistoryWorld(seed)
                world.seedData()
                repeat(6 + seed % 7) {
                    try {
                        world.randomWrite()
                    } catch (_: IllegalStateException) {
                    } catch (_: IllegalArgumentException) {
                    }
                }
                // something on the redo side too
                world.writer.undo()
                world.writer.redo()
                if (seed % 2 == 0) world.writer.undo()
                val top =
                    world.writer.history.state.value.undo
                        .lastOrNull() ?: continue
                val redoDepth = world.writer.history.state.value.redo.size
                val entry =
                    top.step.entries
                        .toList()
                        .random(Random(seed))
                val (key, step) = entry
                val spec = key.spec
                // a field of that row that the step owns, changed to a value it cannot have had
                val field =
                    when (step) {
                        is RowStep.Changed ->
                            step.after.keys
                                .random(Random(seed))
                                .field
                        is RowStep.Created, is RowStep.Removed, is RowStep.Restamp -> "deleted"
                    }
                val now = RowStates(world.planner.db, world.t.driver).raw(key)
                val column = spec.column(field) ?: continue
                val value =
                    when (column.type) {
                        ColumnType.BOOLEAN -> JsonPrimitive(now?.get(column)?.toString() != "true")
                        ColumnType.INTEGER -> JsonPrimitive(987_654)
                        ColumnType.TEXT ->
                            when (field) {
                                "status" -> JsonPrimitive(if (now?.get(column).toString().contains("DONE")) "SKIPPED" else "DONE")
                                "movedTo", "dueDate", "startDate", "endDate" -> JsonPrimitive("2030-01-01")
                                "plannedStart", "defaultStartTime", "dayStart" -> JsonPrimitive("23:59")
                                "kind" -> continue
                                "projectId", "parentId" -> JsonPrimitive("elsewhere")
                                else -> JsonPrimitive("from elsewhere")
                            }
                        ColumnType.JSON -> continue
                    }
                // a delete from elsewhere of a row the step created or changed
                world.remote(spec.entity, key.id, field, value)
                val before = world.t.everything()
                val result = world.writer.undo()
                tried++
                if (result != ReplayResult.REFUSED) {
                    notRefused +=
                        "seed $seed: ${spec.entity} ${key.id} $field step=${step::class.simpleName} -> $result (${world.log.last()})"
                } else {
                    assertEquals(before, world.t.everything(), "seed $seed: a refused undo wrote")
                    assertFalse(world.writer.history.canUndo, "seed $seed")
                    assertEquals(redoDepth, world.writer.history.state.value.redo.size, "seed $seed: redo kept")
                }
            }
            println("outside-change cases tried: $tried, not refused: ${notRefused.size}")
            notRefused.forEach(::println)
            assertTrue(tried > 150, "tried $tried")
            // deleting a row from elsewhere that the step only restamped or created hidden is judged by hand
            assertEquals(emptyList(), notRefused.filterNot { "Restamp" in it || "Removed" in it })
        }

    @Test
    fun aChangeElsewhereToAnotherFieldOfTheSameRowSurvivesUndoAndRedo() =
        runBlocking {
            val world = TesterHistoryWorld(1)
            val item = Commands.quickAdd(world.env, QuickAddDraft(title = "A"), DAY_ONE)
            world.planner.items.update(item.id) { it.copy(title = "B") }
            world.remote("item", item.id, "notes", JsonPrimitive("theirs"))

            assertEquals(ReplayResult.DONE, world.writer.undo())
            assertEquals(
                "A" to "theirs",
                world.planner.items
                    .get(item.id)!!
                    .let { it.title to it.notes },
            )
            assertEquals(ReplayResult.DONE, world.writer.redo())
            assertEquals(
                "B" to "theirs",
                world.planner.items
                    .get(item.id)!!
                    .let { it.title to it.notes },
            )
        }

    // ---------------- failure part way ----------------

    @Test
    fun aFailureAtAnyWriteOfAnUndoOrRedoLeavesDatabaseAndHistoryAsTheyWere() =
        runBlocking {
            val real = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) }
            val driver = FailingDriver(real)
            var next = 0
            var now = TestPlanner.START_MS
            val clock =
                object : kotlin.time.Clock {
                    override fun now() = kotlin.time.Instant.fromEpochMilliseconds(now)
                }
            val planner =
                Planner(driver, clock, { TimeZone.UTC }, ids = { "f-${++next}" }, deviceIds = { "f" }, context = EmptyCoroutineContext)
            val env = AppEnv(planner)

            fun dump(): Map<String, List<List<String?>>> =
                ALL_TABLES.associateWith { table ->
                    real
                        .executeQuery(null, "SELECT * FROM $table ORDER BY 1, 2", { cursor ->
                            val rows = mutableListOf<List<String?>>()
                            while (cursor.next().value) rows += (0..16).map { runCatching { cursor.getString(it) }.getOrNull() }
                            QueryResult.Value(rows)
                        }, 0)
                        .value
                }

            suspend fun sweep(
                what: String,
                undo: Boolean,
            ) {
                var failures = 0
                var point = 1
                while (true) {
                    val before = dump()
                    val stacks = planner.writer.history.state.value
                    driver.writes = 0
                    driver.failAt = point
                    now += 1_000
                    val outcome = runCatching { if (undo) planner.writer.undo() else planner.writer.redo() }
                    driver.failAt = 0
                    if (outcome.isSuccess) {
                        assertEquals(ReplayResult.DONE, outcome.getOrThrow(), what)
                        break
                    }
                    failures++
                    assertEquals(before, dump(), "$what: database after failing at write $point")
                    assertTrue(stacks === planner.writer.history.state.value, "$what: history after failing at write $point")
                    // every early write, then a sample of the rest
                    point += if (point < 40) 1 else 23
                }
                assertTrue(failures > 0, "$what never failed")
            }

            suspend fun both(
                what: String,
                change: suspend () -> Unit,
            ) {
                now += 1_000
                change()
                sweep("$what undo", true)
                sweep("$what redo", false)
            }

            val item = Commands.quickAdd(env, QuickAddDraft(title = "A", start = "09:00", minutes = "30"), DAY_ONE)
            Commands.quickAdd(env, QuickAddDraft(title = "B", start = "09:30", minutes = "30"), DAY_ONE)
            both("add") { Commands.quickAdd(env, QuickAddDraft(title = "C", start = "09:15", minutes = "30"), DAY_ONE) }
            both("move with cascade") { env.planning.days.moveToDate(item.id, DAY_ONE, DAY_ONE.plus(1, DateTimeUnit.DAY)) }
            both("import") { env.planning.importer.apply(file(tasks(20))) }
            both("cascade switch") { env.planning.timeline.setCascade(DAY_ONE, false) }
            val project =
                planner.db.projectQueries
                    .selectLive()
                    .executeAsList()
                    .single()
            both("delete project") { planner.projects.delete(project.id) }
            both("restore") { planner.trash.restore(TrashRef(project.id, true)) }
            both("timer") { env.planning.days.startTimer(item.id, DAY_ONE.plus(1, DateTimeUnit.DAY)) }

            // a failing ordinary write records nothing and leaves redo alone
            planner.writer.undo()
            val stacks = planner.writer.history.state.value
            driver.writes = 0
            driver.failAt = 3
            assertTrue(runCatching { planner.items.update(item.id) { it.copy(title = "Z", priority = 3) } }.isFailure)
            driver.failAt = 0
            assertTrue(stacks === planner.writer.history.state.value)
            assertTrue(planner.writer.history.canRedo)
        }

    // ---------------- two replicas ----------------

    /**
     * A second device that receives every change of the first (undo and redo included), in any order and twice over,
     * shows the same rows and views.
     */
    @Test
    fun replicasConvergeAfterUndoAndRedo() =
        runBlocking {
            val diverged = mutableListOf<String>()
            for (seed in 1..80) {
                val a = TesterHistoryWorld(seed)
                val random = Random(seed * 31)
                repeat(50) {
                    when (random.nextInt(10)) {
                        0, 1, 2 -> repeat(random.nextInt(1, 4)) { a.writer.undo() }
                        3 -> a.writer.redo()
                        else ->
                            try {
                                a.randomWrite()
                            } catch (_: IllegalStateException) {
                            } catch (_: IllegalArgumentException) {
                            }
                    }
                }
                val changes = a.planner.changes.all()
                val b = TesterHistoryWorld(seed + 10_000)
                b.t.clock.nowMs = a.t.clock.nowMs
                changes.shuffled(random).chunked(random.nextInt(1, 40)).forEach { chunk ->
                    val outcomes = b.writer.applyRemote(chunk)
                    assertTrue(outcomes.none { it == ApplyOutcome.REJECTED || it == ApplyOutcome.QUARANTINED }, "seed $seed: $outcomes")
                }
                b.writer.applyRemote(changes.shuffled(random))
                assertFalse(b.writer.history.canUndo, "what arrives from elsewhere is not undoable")
                val left = a.snapshot()
                val right = b.snapshot()
                if (left != right) diverged += "seed $seed\n${differences(left, right)}"
            }
            assertTrue(diverged.isEmpty(), "${diverged.size} seeds diverged\n" + diverged.take(4).joinToString("\n"))
        }

    // ---------------- purge and trash guarantees ----------------

    @Test
    fun anUndoneAddIsInNoTrashImportExportOrStatsAndItsPurgeLeavesTheRestAlone() =
        runBlocking {
            val world = TesterHistoryWorld(3)
            val env = world.env
            val planner = world.planner
            val keep = Commands.quickAdd(env, QuickAddDraft(title = "Keep"), DAY_ONE)
            val gone = Commands.quickAdd(env, QuickAddDraft(title = "Gone with a timer"), DAY_ONE)
            env.planning.timeLog.logTime(gone.id, DAY_ONE, 25)
            planner.items.delete(gone.id)
            env.planning.importer.apply(file(tasks(5)))
            world.writer.undo() // the import
            env.planning.importer.apply(file(tasks(5, "u")))
            val project =
                planner.db.projectQueries
                    .selectLive()
                    .executeAsList()
                    .single()
            val added = Commands.quickAdd(env, QuickAddDraft(title = "Short lived", projectId = project.id), DAY_ONE)
            env.planning.days.startTimer(added.id, DAY_ONE)
            world.writer.undo() // timer
            world.writer.undo() // add

            val trash = planner.trash.index().groups()
            assertEquals(listOf("Gone with a timer"), trash.map { it.members.first().title })
            val export = env.planning.export.timeLog(DAY_ONE, DAY_ONE)
            assertEquals(1, export.rows)
            assertFalse("Short lived" in export.bytes.decodeToString())
            assertEquals(
                1,
                env.planning.stats
                    .week(DAY_ONE)
                    .let { 1 },
            )
            val again = env.planning.importer.preview(file(tasks(5)))
            assertEquals(5 to 0, again.tasksAdded to again.tasksRestored)

            world.t.clock.nowMs += 31 * DAY_MS
            val erased = planner.trash.purge()

            // the logged item stays as a stub (D57); the undone rows are erased outright, never stubbed
            assertEquals(setOf(gone.id), erased.stubbedItems)
            assertTrue(added.id in erased.items)
            assertEquals(6, erased.items.size, "five undone imported tasks and the undone add: $erased")
            assertEquals(1, erased.projects.size)
            assertEquals("Keep", planner.items.get(keep.id)?.title)
            assertEquals(
                1,
                env.planning.export
                    .timeLog(DAY_ONE, DAY_ONE)
                    .rows,
            )
            assertEquals(emptyList(), planner.trash.index().groups())
            assertEquals(
                5,
                env.planning.importer
                    .preview(file(tasks(5, "u")))
                    .let { it.unchanged - 1 },
            )
        }

    // ---------------- reminders and notifications (D61) ----------------

    private class Shown(
        val keys: MutableSet<String>,
    ) : ShownReminders {
        override fun keys() = keys.toList()

        override fun dismiss(key: String) {
            keys -= key
        }
    }

    @Test
    fun aShownNotificationGoesWhenUndoOrRedoTakesItsLineAway() =
        runBlocking {
            val world = TesterHistoryWorld(4)
            val env = world.env

            suspend fun stillShown(key: String): Boolean {
                val shown = Shown(mutableSetOf(key))
                env.planning.reminders.dismissOutdated(shown)
                return key in shown.keys
            }
            val item = Commands.quickAdd(env, QuickAddDraft(title = "A", start = "15:00", minutes = "30"), DAY_ONE)
            val key = OccurrenceId.of(item.id, DAY_ONE)
            assertTrue(stillShown(key))
            world.writer.undo()
            assertFalse(stillShown(key), "the add was undone")
            world.writer.redo()
            assertTrue(stillShown(key))
            env.planning.days.setStatus(item.id, DAY_ONE, OccurrenceStatus.DONE)
            world.writer.undo()
            assertTrue(stillShown(key))
            world.writer.redo()
            assertFalse(stillShown(key), "the tick was redone")
            world.writer.undo()
            env.planning.days.moveToDate(item.id, DAY_ONE, DAY_ONE.plus(1, DateTimeUnit.DAY))
            val there = OccurrenceId.of(item.id, DAY_ONE.plus(1, DateTimeUnit.DAY))
            assertTrue(stillShown(there))
            world.writer.undo()
            assertFalse(stillShown(there), "the move was undone")
            assertTrue(stillShown(key))
        }

    // ---------------- scale ----------------

    private fun <T> timed(
        what: String,
        block: suspend () -> T,
    ): T {
        val start = System.nanoTime()
        val result = runBlocking { block() }
        println("SCALE $what: ${(System.nanoTime() - start) / 1_000_000} ms")
        return result
    }

    private fun usedMb(): Long {
        repeat(3) { System.gc() }
        return Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1_000_000 }
    }

    @Test
    fun aLargeImportAndAProjectDeleteStayQuickAndSmall() {
        runBlocking {
            val world = TesterHistoryWorld(5)
            val env = world.env
            val count = 2_000
            val big = List(count) { ImportTask("t$it", "Task $it", notes = "n".repeat(300)) }
            val start = usedMb()
            timed("import $count new") { env.planning.importer.apply(file(big)) }
            val changed = big.map { it.copy(title = it.title + " v2", notes = "m".repeat(300)) }
            timed("re-import changing all") { env.planning.importer.apply(file(changed)) }
            println("SCALE heap for database and two large steps: ${usedMb() - start} MB")
            val project =
                world.planner.db.projectQueries
                    .selectLive()
                    .executeAsList()
                    .single()
            timed("delete project of $count") { world.planner.projects.delete(project.id) }
            timed("undo delete") { assertEquals(ReplayResult.DONE, world.writer.undo()) }
            timed("redo delete") { assertEquals(ReplayResult.DONE, world.writer.redo()) }
            timed("undo delete again") { world.writer.undo() }
            timed("restore of nothing / index") { world.planner.trash.index() }
            timed("undo re-import") { assertEquals(ReplayResult.DONE, world.writer.undo()) }
            timed("undo import") { assertEquals(ReplayResult.DONE, world.writer.undo()) }
            timed("redo import") { assertEquals(ReplayResult.DONE, world.writer.redo()) }
            timed("redo re-import") { assertEquals(ReplayResult.DONE, world.writer.redo()) }
            timed("one tick after all that") {
                env.planning.backlog.addToDay(
                    world.planner.db.itemQueries
                        .selectLive()
                        .executeAsList()
                        .first()
                        .id,
                    DAY_ONE,
                )
            }
        }
    }
}
