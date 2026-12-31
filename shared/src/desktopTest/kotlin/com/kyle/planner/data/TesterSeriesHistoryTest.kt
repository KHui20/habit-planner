@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth", "SwallowedException")

package com.kyle.planner.data

import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.planning.SeriesScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tester (T-035, T-036): every other user write (moves, copies, imports, trash, timers, ticks) mixed with the series
 * deletes, Restores, scoped changes and repeat changes, then all of it undone and redone. Every row with every column,
 * and every view, must come back exactly.
 */
class TesterSeriesHistoryTest {
    private val start = LocalDate(2026, 12, 24)

    private class Counts {
        val done = mutableMapOf<String, Int>()

        fun add(name: String) {
            done[name] = (done[name] ?: 0) + 1
        }
    }

    private suspend fun TesterHistoryWorld.seriesWrite(
        random: Random,
        n: Int,
        counts: Counts,
    ) {
        t.clock.nowMs += 1_000
        group = null
        val repeating =
            planner.items
                .observeAll()
                .first()
                .filter {
                    planner.db.scheduleQueries
                        .selectForItem(it.id)
                        .executeAsList()
                        .isNotEmpty()
                }
        val item = repeating.randomOrNull(random) ?: return
        val date = start.plus(random.nextInt(-3, 8), DateTimeUnit.DAY)
        val scope = SeriesScope.entries.random(random)
        val op = random.nextInt(8)
        val done =
            when (op) {
                0 -> planning.series.removeOne(item.id, date)
                1 -> planning.series.removeFollowing(item.id, date)
                2 ->
                    planner.db.occurrenceQueries
                        .selectForItem(item.id)
                        .executeAsList()
                        .filter { it.moved_to == it.date }
                        .randomOrNull(random)
                        ?.let { planning.series.restore(item.id, LocalDate.parse(it.date)) } ?: false
                3, 4, 5 -> {
                    val change =
                        when (random.nextInt(6)) {
                            0 -> SeriesValues(title = "t$n")
                            1 -> SeriesValues(notes = "notes$n")
                            2 -> SeriesValues(start = Pinned(LocalTime(n / 60 % 24, n % 60).takeIf { random.nextInt(5) > 0 }))
                            3 -> SeriesValues(minutes = Pinned((31 + n).takeIf { random.nextInt(5) > 0 }))
                            4 -> SeriesValues(reminder = Pinned((11 + n).takeIf { random.nextInt(5) > 0 }))
                            else -> SeriesValues(target = Pinned((21 + n).takeIf { random.nextInt(5) > 0 }))
                        }
                    planning.seriesEdits.change(item.id, date, scope, change)
                }
                6 -> {
                    val rule =
                        when (random.nextInt(4)) {
                            0 -> Recurrence.Daily
                            1 -> Recurrence.Weekdays(setOf(DayOfWeek.entries.random(random), DayOfWeek.THURSDAY))
                            2 -> Recurrence.EveryNDays(random.nextInt(2, 4), date)
                            else -> null
                        }
                    planning.seriesEdits.setRule(
                        item.id,
                        date,
                        if (scope ==
                            SeriesScope.ALL
                        ) {
                            scope
                        } else {
                            SeriesScope.THIS_AND_FOLLOWING
                        },
                        rule,
                    )
                    true
                }
                else -> planning.days.undoMove(item.id, date)
            }
        if (done) counts.add("op$op")
        log += "series op=$op ${item.id} $date $scope done=$done"
    }

    private fun walk(
        seed: Int,
        counts: Counts,
    ) = runBlocking {
        val world = TesterHistoryWorld(seed)
        val random = Random(seed * 7919)
        world.seedData()
        val history = world.writer.history
        val states = ArrayDeque<Map<String, String>>()
        states.addLast(world.snapshot())
        // the autosave group of the step on top; a later autosave of the same visit joins it
        var topGroup: Any? = null
        repeat(STEPS) { n ->
            val top =
                history.state.value.undo
                    .lastOrNull()
            val redoDepth = history.state.value.redo.size
            try {
                if (random.nextBoolean()) world.randomWrite() else world.seriesWrite(random, n, counts)
            } catch (refused: IllegalStateException) {
                world.log += "refused: ${refused.message}"
            } catch (refused: IllegalArgumentException) {
                world.log += "refused: ${refused.message}"
            }
            val now = world.snapshot()
            val state = history.state.value
            val recorded = state.undo.lastOrNull() !== top || state.redo.size != redoDepth
            if (recorded) {
                val group = world.group
                val joined = group != null && group == topGroup && states.size > 1
                if (joined) states.removeLast()
                // a visit that ends where it began is no step at all
                if (!joined || states.last() != now) states.addLast(now)
                if (states.size > UNDO_LIMIT + 1) states.removeFirst()
                topGroup = group
            } else {
                assertEquals(states.last(), now, "seed $seed: a change that cannot be undone\n${world.log.takeLast(6).joinToString("\n")}")
            }
        }
        assertEquals(history.depth, states.size - 1, "seed $seed")
        for (i in states.size - 2 downTo 0) {
            world.t.clock.nowMs += 1_000
            val result = world.writer.undo()
            assertEquals(ReplayResult.DONE, result, "seed $seed undo to step $i\n${world.log.takeLast(20).joinToString("\n")}")
            val now = world.snapshot()
            assertTrue(
                now == states[i],
                "seed $seed undo to step $i\n${differences(states[i], now)}\n${world.log.takeLast(20).joinToString("\n")}",
            )
        }
        for (i in 1 until states.size) {
            world.t.clock.nowMs += 1_000
            assertEquals(ReplayResult.DONE, world.writer.redo(), "seed $seed redo to step $i")
            val now = world.snapshot()
            assertTrue(
                now == states[i],
                "seed $seed redo to step $i\n${differences(states[i], now)}\n${world.log.takeLast(20).joinToString("\n")}",
            )
        }
    }

    @Test
    fun seriesChangesMixedWithEveryOtherWriteUndoAndRedoExactly() {
        val counts = Counts()
        for (seed in 1..SEEDS) walk(seed, counts)
        // every kind of series write did happen
        assertTrue((0..6).all { (counts.done["op$it"] ?: 0) > 2 }, "too few: ${counts.done}")
    }

    private companion object {
        const val SEEDS = 14
        const val STEPS = 110
    }
}
