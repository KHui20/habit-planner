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

import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.sync.Hlc
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

private const val DAY = 86_400_000L

/** T-030 (D66): the deletion date across Undo, Redo, hand deletes, imports, restarts and the 30-day purge. */
class TesterDeletedSinceTest {
    private fun wall(clock: String) = Hlc.decode(clock).wallMs

    private fun daysIn(clock: String) = (wall(clock) - TestPlanner.START_MS) / DAY

    private fun TesterHistoryWorld.dates() = trashDates().mapValues { daysIn(it.value) }

    private fun TesterHistoryWorld.later(ms: Long) {
        t.clock.nowMs += ms
    }

    /** The date the trash screen shows for each row in it: that of the group it is listed in. */
    private suspend fun TesterHistoryWorld.shown(): Map<String, String> {
        val out = HashMap<String, String>()
        planner.trash.index().groups().forEach { group ->
            group.members.forEach { out[(if (it.ref.isProject) "project/" else "item/") + it.ref.id] = group.deletedClock }
        }
        return out
    }

    private class Tally {
        var purgedRows = 0
        var replays = 0
        var refused = 0
        var newDates = 0
    }

    /**
     * Random use with days passing, Undo, Redo, process death and the purge. Rules checked after every operation:
     * a user write dates what it puts into the trash "now" and leaves every other date alone; Undo and Redo put the
     * dates back exactly; the purge takes nothing that is not in the trash, nor anything sooner than 30 days after
     * the date of the row and the date the trash shows for it; a date is never later than "now".
     */
    private fun walk(
        seed: Int,
        tally: Tally,
    ) = runBlocking {
        val world = TesterHistoryWorld(seed)
        world.seedData()
        val random = world.random
        val undo = ArrayDeque<Pair<Map<String, String>, Map<String, String>>>()
        val redo = ArrayDeque<Pair<Map<String, String>, Map<String, String>>>()
        var topGroup: Any? = null
        var purged = false // only the purge changes rows behind the history's back
        val gone = mutableSetOf<String>()

        fun fail(what: String): Nothing = fail("seed $seed: $what\n${world.log.takeLast(30).joinToString("\n")}")

        repeat(160) {
            world.later(
                when (random.nextInt(12)) {
                    0 -> random.nextLong(10, 45) * DAY
                    1, 2, 3 -> random.nextLong(1, 4) * DAY
                    4 -> 30 * DAY - 1_000
                    else -> 1_000
                },
            )
            val roll = random.nextInt(100)
            val before = world.trashDates()
            when {
                roll < 26 -> {
                    val back = roll < 18
                    val step = (if (back) undo else redo).removeLastOrNull() ?: return@repeat
                    world.log += if (back) "UNDO" else "REDO"
                    topGroup = null
                    val result = if (back) world.writer.undo() else world.writer.redo()
                    val after = world.trashDates()
                    when (result) {
                        ReplayResult.DONE -> {
                            tally.replays++
                            (if (back) redo else undo).addLast(step)
                            val from = if (back) step.second else step.first
                            val to = if (back) step.first else step.second
                            // only the rows this step moved or could move; the purge may have taken others since
                            (from.keys + to.keys).filter { from[it] != to[it] && it !in gone }.forEach { key ->
                                if (after[key] !=
                                    to[key]
                                ) {
                                    fail("$key dated ${after[key]} after ${if (back) "undo" else "redo"}, was ${to[key]}")
                                }
                            }
                            after.forEach { (key, date) ->
                                val known = before[key] ?: to[key]
                                if (date != known) fail("$key changed its date in a replay: $known -> $date")
                            }
                        }
                        ReplayResult.REFUSED -> {
                            tally.refused++
                            if (!purged) fail("refused although nothing outside the history has written")
                            if (back) undo.clear() else redo.clear()
                            assertEquals(before, after, "seed $seed: refused replay wrote")
                        }
                        ReplayResult.NOTHING -> fail("nothing to replay, the model had a step")
                    }
                }
                roll < 30 -> {
                    world.log += "DEATH"
                    world.writer.history.clear()
                    undo.clear()
                    redo.clear()
                    topGroup = null
                }
                roll < 42 -> {
                    val shown = world.shown()
                    val now = world.t.clock.nowMs
                    world.log += "PURGE at ${(now - TestPlanner.START_MS) / DAY}"
                    val result = world.planner.trash.purge()
                    val taken =
                        (result.items + result.stubbedItems).map { "item/$it" } +
                            (result.projects + result.stubbedProjects).map { "project/$it" }
                    taken.forEach { key ->
                        val own = before[key]
                        if (own == null) {
                            // an undone add is in no trash; D57 lets the purge tidy it
                            if (key in shown) fail("purged $key which was not in the trash")
                            return@forEach
                        }
                        if (now - wall(own) < 30 * DAY) fail("purged $key ${(now - wall(own)) / DAY} days after its delete")
                        val date = shown[key] ?: fail("$key was not listed in the trash")
                        if (now - wall(date) < 30 * DAY) fail("purged $key ${(now - wall(date)) / DAY} days after the date shown")
                    }
                    if (taken.isNotEmpty()) purged = true
                    tally.purgedRows += taken.size
                    gone += taken
                    val after = world.trashDates()
                    after.forEach { (key, date) -> if (before[key] != date) fail("the purge moved the date of $key") }
                }
                else -> {
                    val top =
                        world.writer.history.state.value.undo
                            .lastOrNull()
                    val redoDepth = world.writer.history.state.value.redo.size
                    try {
                        world.randomWrite()
                    } catch (refused: IllegalStateException) {
                        world.log += "refused: ${refused.message}"
                    } catch (refused: IllegalArgumentException) {
                        world.log += "refused: ${refused.message}"
                    }
                    val now = world.t.clock.nowMs
                    val after = world.trashDates()
                    after.forEach { (key, date) ->
                        val was = before[key]
                        if (was == null) {
                            tally.newDates++
                            if (wall(date) !=
                                now
                            ) {
                                fail("$key entered the trash dated ${daysIn(date)}, now ${(now - TestPlanner.START_MS) / DAY}")
                            }
                        } else if (was != date) {
                            fail("a user write moved the date of $key: ${daysIn(was)} -> ${daysIn(date)}")
                        }
                    }
                    val state = world.writer.history.state.value
                    if (state.undo.lastOrNull() !== top || state.redo.size != redoDepth) {
                        val group = world.group
                        val joined = if (group != null && group == topGroup) undo.removeLastOrNull() else null
                        undo.addLast((joined?.first ?: before) to after)
                        redo.clear()
                        topGroup = group
                        while (undo.size > state.undo.size) undo.removeFirst()
                    }
                }
            }
            world.trashDates().forEach { (key, date) ->
                if (wall(date) > world.t.clock.nowMs) fail("$key is dated in the future")
            }
        }
    }

    @Test
    fun randomUseWithDaysPassingNeverMovesADateOrPurgesEarly() {
        val tally = Tally()
        val failures = mutableListOf<String>()
        // raise the range when hunting: 120 seeds passed on 2026-12-30
        for (seed in 1..30) {
            try {
                walk(seed, tally)
            } catch (e: AssertionError) {
                failures += e.message.orEmpty()
            }
        }
        println("T-030 walk: replays=${tally.replays} refused=${tally.refused} newDates=${tally.newDates} purged=${tally.purgedRows}")
        assertTrue(failures.isEmpty(), "${failures.size} seeds failed\n" + failures.take(4).joinToString("\n\n"))
        assertTrue(tally.replays > 500 && tally.newDates > 300 && tally.purgedRows > 100, "the walk exercised too little")
    }

    private suspend fun TesterHistoryWorld.import(vararg tasks: ImportTask) {
        planning.importer.apply(ImportFile(listOf(ImportProject("P", "Proj", tasks = tasks.toList()))))
    }

    private fun TesterHistoryWorld.id(title: String) =
        planner.db.itemQueries
            .selectAll()
            .executeAsList()
            .single { it.title == title }
            .id

    private val family = ImportTask("a", "parent", subtasks = listOf(ImportTask("b", "child")))

    @Test
    fun anImportThatRestoresTrashedRowsKeepsTheirDateThroughUndoRedoAndThePurge() =
        runBlocking {
            val world = TesterHistoryWorld(1)
            world.import(family)
            val parent = world.id("parent")
            val child = world.id("child")
            world.planner.items.delete(parent) // day 0, both
            world.later(7 * DAY)
            world.import(family) // brings both back
            assertEquals(emptyMap(), world.dates())
            world.later(5 * DAY)
            repeat(3) {
                assertEquals(ReplayResult.DONE, world.writer.undo())
                assertEquals(mapOf("item/$parent" to 0L, "item/$child" to 0L), world.dates())
                assertEquals(
                    listOf(0L),
                    world.planner.trash
                        .index()
                        .groups()
                        .map { daysIn(it.deletedClock) },
                )
                assertEquals(ReplayResult.DONE, world.writer.redo())
                assertEquals(emptyMap(), world.dates())
                world.later(DAY)
            }
            assertEquals(ReplayResult.DONE, world.writer.undo())
            world.writer.history.clear() // the process dies
            world.later(30 * DAY - 1 - (world.t.clock.nowMs - TestPlanner.START_MS))
            assertEquals(PurgeResult(), world.planner.trash.purge(), "one millisecond short of 30 days")
            world.later(1_000)
            assertEquals(
                setOf(parent, child),
                world.planner.trash
                    .purge()
                    .items,
            )
            assertEquals(emptyMap(), world.dates())
        }

    @Test
    fun aParentRestoredAloneByAnImportLeavesTheChildItsOwnDate() =
        runBlocking {
            val world = TesterHistoryWorld(2)
            world.import(family)
            val parent = world.id("parent")
            val child = world.id("child")
            world.planner.items.delete(parent) // day 0
            world.later(3 * DAY)
            world.import(ImportTask("a", "parent")) // the file no longer names the child
            assertEquals(mapOf("item/$child" to 0L), world.dates())
            world.later(3 * DAY)
            world.planner.items.delete(parent) // by hand, day 6
            assertEquals(mapOf("item/$parent" to 6L, "item/$child" to 0L), world.dates())

            // unwind both and go forward again, twice
            repeat(2) {
                world.later(DAY)
                assertEquals(ReplayResult.DONE, world.writer.undo())
                assertEquals(mapOf("item/$child" to 0L), world.dates())
                assertEquals(ReplayResult.DONE, world.writer.undo())
                assertEquals(mapOf("item/$parent" to 0L, "item/$child" to 0L), world.dates())
                assertEquals(
                    1,
                    world.planner.trash
                        .index()
                        .groups()
                        .size,
                    "one group again, as before the import",
                )
                assertEquals(ReplayResult.DONE, world.writer.redo())
                assertEquals(ReplayResult.DONE, world.writer.redo())
                assertEquals(mapOf("item/$parent" to 6L, "item/$child" to 0L), world.dates())
            }
        }

    @Test
    fun aRowRestoredByHandAndDeletedAgainIsKeptThirtyDaysFromThen() =
        runBlocking {
            val world = TesterHistoryWorld(3)
            world.import(family)
            val parent = world.id("parent")
            world.planner.items.delete(parent)
            world.later(10 * DAY)
            world.writer.undo()
            world.writer.redo() // carries the mark, day 0
            world.later(19 * DAY)
            assertIs<RestoreResult.Restored>(world.planner.trash.restore(TrashRef(parent))) // day 29
            world.planner.items.delete(parent) // by hand again, day 29
            assertEquals(listOf(29L, 29L), world.dates().values.toList())
            // the older mark must not reach the new delete, on any later day short of 30
            for (day in listOf(1L, 10L, 29L)) {
                world.later(29 * DAY + day * DAY - (world.t.clock.nowMs - TestPlanner.START_MS))
                assertEquals(PurgeResult(), world.planner.trash.purge(), "day ${29 + day}")
            }
            world.later(DAY)
            assertEquals(
                2,
                world.planner.trash
                    .purge()
                    .items.size,
            )
        }

    @Test
    fun aSecondDeviceFedTheChangesShuffledAgreesOnEveryDate() =
        runBlocking {
            var checked = 0
            for (seed in 1..40) {
                val world = TesterHistoryWorld(seed)
                world.seedData()
                repeat(50) {
                    world.later(world.random.nextLong(1, 3) * DAY)
                    try {
                        when (world.random.nextInt(8)) {
                            0, 1 -> world.writer.undo()
                            2 -> world.writer.redo()
                            else -> world.randomWrite()
                        }
                    } catch (_: IllegalStateException) {
                    } catch (_: IllegalArgumentException) {
                    }
                }
                val changes = world.planner.changes.all()
                for (order in listOf(changes, changes.reversed(), changes.shuffled(world.random))) {
                    val other = TesterHistoryWorld(seed + 10_000)
                    other.later(world.t.clock.nowMs - other.t.clock.nowMs)
                    order.chunked(7).forEach { other.writer.applyRemote(it) }
                    // the other device has its own ids only for what it was sent
                    assertEquals(world.trashDates(), other.trashDates(), "seed $seed")
                    assertTrue(!other.writer.history.canUndo)
                }
                checked += world.trashDates().size
            }
            assertTrue(checked > 100, "only $checked trashed rows compared")
        }
}
