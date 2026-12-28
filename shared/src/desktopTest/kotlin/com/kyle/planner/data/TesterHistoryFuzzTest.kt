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

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * T-025 (acceptance 5): random sequences over every user write, mixed with Undo and Redo, against a model of the two
 * stacks that holds the snapshot before and after each step. A failure names the seed and the operations.
 */
class TesterHistoryFuzzTest {
    private class Model(
        val world: TesterHistoryWorld,
    ) {
        val undo = ArrayDeque<Pair<Map<String, String>, Map<String, String>>>()
        val redo = ArrayDeque<Pair<Map<String, String>, Map<String, String>>>()
        val anomalies = mutableListOf<String>()

        /** The autosave group of the step on top; a later autosave of the same visit joins it. */
        private var topGroup: Any? = null

        fun failure(
            what: String,
            expected: Map<String, String>,
            actual: Map<String, String>,
        ): Nothing =
            fail(
                "$what\n${differences(expected, actual)}\nlast operations:\n" +
                    world.log.takeLast(25).joinToString("\n"),
            )

        suspend fun change() {
            val before = world.snapshot()
            val top =
                world.writer.history.state.value.undo
                    .lastOrNull()
            val redoDepth = world.writer.history.state.value.redo.size
            val name =
                try {
                    world.randomWrite()
                } catch (refused: IllegalStateException) {
                    "refused: ${refused.message}".also { world.log += it }
                } catch (refused: IllegalArgumentException) {
                    "refused: ${refused.message}".also { world.log += it }
                }
            val after = world.snapshot()
            val state = world.writer.history.state.value
            val recorded = state.undo.lastOrNull() !== top || state.redo.size != redoDepth
            if (after != before) {
                if (!recorded) failure("visible change not recorded: $name", before, after)
                assertEquals(0, state.redo.size, "redo not cleared by $name\n${world.log.takeLast(5)}")
            } else if (recorded) {
                anomalies += name
            }
            if (recorded) {
                val group = world.group
                val joined = if (group != null && group == topGroup) undo.removeLastOrNull() else null
                val from = joined?.first ?: before
                // a visit that ends where it began is no step at all
                if (joined == null || from != after) undo.addLast(from to after)
                if (undo.size > UNDO_LIMIT) undo.removeFirst()
                redo.clear()
                topGroup = group
            }
            assertEquals(undo.size, world.writer.history.depth, "depth after $name\n${world.log.takeLast(10)}")
            assertEquals(redo.size, world.writer.history.state.value.redo.size, "redo depth after $name\n${world.log.takeLast(10)}")
        }

        suspend fun undoOne() {
            world.t.clock.nowMs += 1_000
            world.log += "UNDO"
            val step = undo.removeLastOrNull()
            if (step == null) {
                assertEquals(ReplayResult.NOTHING, world.writer.undo())
                return
            }
            val current = world.snapshot()
            topGroup = null
            val result = world.writer.undo()
            if (result != ReplayResult.DONE) failure("undo was $result", step.first, current)
            val now = world.snapshot()
            if (now != step.first) failure("undo did not restore", step.first, now)
            redo.addLast(step)
        }

        suspend fun redoOne() {
            world.t.clock.nowMs += 1_000
            world.log += "REDO"
            val step = redo.removeLastOrNull()
            if (step == null) {
                assertEquals(ReplayResult.NOTHING, world.writer.redo())
                return
            }
            val current = world.snapshot()
            topGroup = null
            val result = world.writer.redo()
            if (result != ReplayResult.DONE) failure("redo was $result", step.second, current)
            val now = world.snapshot()
            if (now != step.second) failure("redo did not restore", step.second, now)
            undo.addLast(step)
        }
    }

    private fun run(
        seed: Int,
        operations: Int,
    ): List<String> =
        runBlocking {
            val model = Model(TesterHistoryWorld(seed))
            try {
                model.world.seedData()
                repeat(operations) {
                    val roll = model.world.random.nextInt(100)
                    when {
                        roll < 10 -> repeat(model.world.random.nextInt(1, 6)) { model.undoOne() }
                        roll < 16 -> repeat(model.world.random.nextInt(1, 4)) { model.redoOne() }
                        else -> model.change()
                    }
                }
                repeat(model.undo.size + 1) { model.undoOne() }
                repeat(model.redo.size + 1) { model.redoOne() }
            } catch (e: Throwable) {
                throw AssertionError("seed $seed: ${e.message}", e)
            }
            model.world.log.forEach { line ->
                val key = line.substringBefore(' ').takeWhile { it != ':' }
                tally[key] = (tally[key] ?: 0) + 1
            }
            model.anomalies
        }

    private val tally = sortedMapOf<String, Int>()

    /** Runs every seed and reports every one that fails, not only the first. */
    private fun many(
        seeds: IntRange,
        operations: Int,
    ) {
        val failures = mutableListOf<String>()
        val anomalies = mutableListOf<String>()
        for (seed in seeds) {
            try {
                anomalies += run(seed, operations).map { "seed $seed: $it" }
            } catch (e: AssertionError) {
                failures += e.message.orEmpty()
            }
        }
        println("operations run: $tally")
        println("steps that changed nothing visible: ${anomalies.size}")
        anomalies.take(30).forEach { println("  $it") }
        assertTrue(failures.isEmpty(), "${failures.size} seeds of ${seeds.count()} failed\n" + failures.take(5).joinToString("\n\n"))
    }

    @Test
    fun shortRandomSessions() = many(1..40, 40)

    @Test
    fun longRandomSessionsPastTheCap() = many(1_000..1_003, 200)
}
