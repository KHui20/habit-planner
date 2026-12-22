package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Settings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEED = 20261222
private const val SCENARIOS = 1_500
private const val OPS = 25

/**
 * The oracle's picture of a day, written from the documented rule (D15, behaviour-rules section 4): a chain of blocks,
 * each with a length and the free time after it, hanging from the start of the first one. Nothing here calls Cascade.
 */
private data class Block(
    val id: String,
    val length: Int,
    val gapAfter: Int,
)

private data class Chain(
    val anchor: Int,
    val blocks: List<Block>,
) {
    fun starts(): Map<String, Int> {
        var at = anchor
        return blocks.associate { b -> (b.id to at).also { at += b.length + b.gapAfter } }
    }

    companion object {
        /** [lines] are (id, start, length), non-overlapping. */
        fun of(lines: List<Triple<String, Int, Int>>): Chain {
            val sorted = lines.sortedBy { it.second }
            val blocks =
                sorted.mapIndexed { i, (id, start, length) ->
                    val next = sorted.getOrNull(i + 1)?.second ?: (start + length)
                    Block(id, length, next - (start + length))
                }
            return Chain(sorted.firstOrNull()?.second ?: 0, blocks)
        }
    }
}

private fun oracleResize(
    lines: List<Triple<String, Int, Int>>,
    id: String,
    length: Int,
): Map<String, Int> {
    val chain = Chain.of(lines)
    return chain.copy(blocks = chain.blocks.map { if (it.id == id) it.copy(length = length) else it }).starts()
}

private fun oracleMove(
    lines: List<Triple<String, Int, Int>>,
    id: String,
    index: Int,
): Map<String, Int> {
    val chain = Chain.of(lines)
    val moved = chain.blocks.first { it.id == id }
    val rest = chain.blocks.filter { it.id != id }.toMutableList()
    rest.add(index.coerceIn(0, rest.size), moved)
    return chain.copy(blocks = rest).starts()
}

private fun oracleRemove(
    lines: List<Triple<String, Int, Int>>,
    id: String,
): Map<String, Int> {
    val chain = Chain.of(lines)
    return chain.copy(blocks = chain.blocks.filter { it.id != id }).starts()
}

/** "Set a start: never before the previous item ends; later items are pushed only if they would overlap." */
private fun oraclePlace(
    lines: List<Triple<String, Int, Int>>,
    id: String,
    wanted: Int,
    length: Int,
): Map<String, Int> {
    val others = lines.filter { it.first != id }.sortedBy { it.second }
    val before = others.filter { it.second <= wanted }
    val after = others.filter { it.second > wanted }
    val result = before.associate { it.first to it.second }.toMutableMap()
    var free = before.maxOfOrNull { it.second + it.third } ?: 0
    val own = maxOf(wanted, if (before.isEmpty()) wanted else free)
    result[id] = own
    free = own + length
    for ((other, start, len) in after) {
        val at = maxOf(start, free)
        result[other] = at
        free = at + len
    }
    return result
}

/** Tester (T-020): cascade against an independent oracle, through the public placement functions. */
class TesterCascadeOracleTest {
    private val date = MON

    private class Board(
        val dayStart: LocalTime,
        val lines: MutableMap<String, Occurrence>,
        val cascade: Boolean,
    ) {
        fun data(): PlanningData {
            val items = lines.keys.map { task(it) }
            return planningData(
                items,
                lines.values.toList(),
                settings = Settings(dayStart = dayStart),
                cascadeOff = if (cascade) emptyList() else listOf(MON),
            )
        }

        fun start(o: Occurrence): Int? = o.plannedStart?.let { TimeMath.logicalMinute(it, dayStart) + o.startDayOffset * 1440 }

        fun timed(): List<Triple<String, Int, Int>> =
            lines.values
                .filter { it.plannedStart != null && it.status != OccurrenceStatus.MOVED }
                .map { Triple(it.itemId, start(it)!!, maxOf(1, it.plannedMinutes ?: 0)) }
                .sortedBy { it.second }

        fun time(logical: Int): LocalTime = TimeMath.timeAt(logical, dayStart)

        fun write(changed: List<Occurrence>) = changed.forEach { lines[it.itemId] = it }

        fun assertNoOverlap(context: String) {
            timed().zipWithNext().forEach { (a, b) -> assertTrue(a.second + a.third <= b.second, "overlap $a $b ($context)") }
        }
    }

    private fun randomBoard(
        random: Random,
        cascade: Boolean,
    ): Board {
        val dayStart = listOf(LocalTime(0, 0), LocalTime(2, 0), LocalTime(4, 30)).random(random)
        val board = Board(dayStart, mutableMapOf(), cascade)
        // half the boards start late in the day so lines spill past its end ("+1 day")
        var cursor = if (random.nextBoolean()) random.nextInt(0, 600) else random.nextInt(1_250, 1_420)
        repeat(random.nextInt(1, 7)) { i ->
            val id = "t$i"
            val minutes = if (random.nextInt(6) == 0) null else random.nextInt(1, 120)
            val occurrence = line(id, minutes = minutes)
            board.lines[id] = TimeMath.withStartMinute(occurrence, cursor, dayStart)
            cursor += maxOf(1, minutes ?: 0) + if (random.nextBoolean()) 0 else random.nextInt(1, 90)
        }
        repeat(random.nextInt(0, 3)) { i -> board.lines["u$i"] = line("u$i", minutes = null) }
        // a MOVED line at a time that would collide: it is never a slot and must never change
        if (random.nextInt(3) == 0) {
            board.lines["gone"] =
                line("gone", start = board.time(random.nextInt(0, 1_400)), minutes = 500, status = OccurrenceStatus.MOVED, movedTo = TUE)
        }
        return board
    }

    @Test
    fun theOracleItselfFollowsTheWorkedExamples() {
        // B2: 09:00 30, 09:30 30, 10:30 30 (30 free after the second); lengthen the first to 60
        val day = listOf(Triple("a", 540, 30), Triple("b", 570, 30), Triple("c", 630, 30))
        assertEquals(mapOf("a" to 540, "b" to 600, "c" to 660), oracleResize(day, "a", 60))
        // B3: drag the last to the top, the day keeps its first start; the gap after b stays with b
        assertEquals(mapOf("c" to 540, "a" to 570, "b" to 600), oracleMove(day, "c", 0))
        assertEquals(mapOf("a" to 540, "c" to 570), oracleRemove(day, "b"))
        assertEquals(mapOf("a" to 540, "new" to 570, "b" to 615, "c" to 645), oraclePlace(day, "new", 550, 45))
    }

    @Test
    fun cascadeOnMatchesTheOracleForRandomDays() {
        repeat(SCENARIOS) { n ->
            val random = Random(SEED + n)
            val board = randomBoard(random, cascade = true)
            repeat(OPS) { step -> applyAndCompare(board, random, "seed ${SEED + n} step $step") }
        }
    }

    private fun applyAndCompare(
        board: Board,
        random: Random,
        context: String,
    ) {
        val ids =
            board.lines.values
                .filter { it.status != OccurrenceStatus.MOVED }
                .map { it.itemId }
                .sorted()
        val id = ids.random(random)
        val line = board.lines.getValue(id)
        val timed = board.timed()
        val isTimed = line.plannedStart != null
        val minutes = if (random.nextInt(5) == 0) null else random.nextInt(1, 200)
        val length = maxOf(1, minutes ?: 0)
        val expected = timed.associate { it.first to it.second }.toMutableMap()
        val changed: List<Occurrence>
        when (random.nextInt(4)) {
            0 -> {
                if (!isTimed) return
                changed = Timeline.resize(board.data(), date, id, minutes)
                expected.putAll(oracleResize(timed, id, length))
            }
            1 -> {
                if (!isTimed) return
                val index = random.nextInt(0, timed.size)
                changed = Timeline.moveTo(board.data(), date, id, index)
                expected.putAll(oracleMove(timed, id, index))
            }
            2 -> {
                val wanted = random.nextInt(0, 1_440)
                val time = board.time(wanted)
                changed = Timeline.setTimeFrame(board.data(), date, id, time, minutes)
                if (time == line.plannedStart) {
                    expected.putAll(oracleResize(timed, id, length))
                } else {
                    expected.clear()
                    expected.putAll(oraclePlace(timed, id, wanted, length))
                }
            }
            else -> {
                changed = Timeline.setTimeFrame(board.data(), date, id, null, minutes)
                if (isTimed) {
                    expected.clear()
                    expected.putAll(oracleRemove(timed, id))
                }
            }
        }
        assertTrue(changed.none { it.itemId == "gone" }, "a MOVED line was rewritten ($context)")
        assertTrue(changed.all { board.lines.getValue(it.itemId) != it }, "unchanged rows returned ($context)")
        board.write(changed)
        assertEquals(expected.toMap(), board.timed().associate { it.first to it.second }, context)
        board.assertNoOverlap(context)
        board.timed().forEach { (lineId, start, _) ->
            val o = board.lines.getValue(lineId)
            assertEquals(start.floorDiv(1_440), o.startDayOffset, "\"+1 day\" flag of $lineId ($context)")
        }
    }

    @Test
    fun cascadeOffChangesOnlyTheEditedLine() {
        repeat(SCENARIOS) { n ->
            val random = Random(SEED * 2 + n)
            val board = randomBoard(random, cascade = false)
            repeat(OPS) { step ->
                val context = "seed $n step $step"
                val ids =
                    board.lines.values
                        .filter { it.status != OccurrenceStatus.MOVED }
                        .map { it.itemId }
                        .sorted()
                val id = ids.random(random)
                val line = board.lines.getValue(id)
                val before = board.lines.toMap()
                val time = if (random.nextInt(4) == 0) null else board.time(random.nextInt(0, 1_440))
                val minutes = if (random.nextInt(5) == 0) null else random.nextInt(1, 200)
                val drag = random.nextInt(4) == 0 && line.plannedStart != null
                val changed =
                    if (drag) {
                        Timeline.moveTo(board.data(), date, id, random.nextInt(0, board.timed().size))
                    } else {
                        Timeline.setTimeFrame(board.data(), date, id, time, minutes)
                    }
                board.write(changed)
                for ((other, old) in before) {
                    if (other == id) continue
                    val new = board.lines.getValue(other)
                    // a drag may re-key lines that share a start; their time frame never moves
                    assertEquals(if (drag) old.copy(sortKey = new.sortKey) else old, new, "$other changed ($context)")
                }
                if (!drag) {
                    val edited = board.lines.getValue(id)
                    assertEquals(time, edited.plannedStart, context)
                    assertEquals(minutes, edited.plannedMinutes, context)
                }
            }
        }
    }

    @Test
    fun placingSeveralCopiesNeverOverlapsAndSkipsMovedAwayItems() {
        repeat(SCENARIOS) { n ->
            val random = Random(SEED * 5 + n)
            val board = randomBoard(random, cascade = true)
            val incoming =
                List(random.nextInt(1, 4)) { i ->
                    TimeMath.withStartMinute(line("n$i", minutes = random.nextInt(1, 90)), random.nextInt(0, 1_440), board.dayStart)
                }
            val requested = if ("gone" in board.lines) incoming + line("gone", start = at(9), minutes = 10) else incoming
            val items = (board.lines.keys + incoming.map { it.itemId }).distinct().map { task(it) }
            val data =
                planningData(items, board.lines.values.toList(), settings = Settings(dayStart = board.dayStart))
            val expected = board.timed().associate { it.first to it.second }.toMutableMap()
            var lines = board.timed()
            for (copy in incoming) {
                val wanted = board.start(copy)!!
                val minutes = maxOf(1, checkNotNull(copy.plannedMinutes))
                val placed = oraclePlace(lines, copy.itemId, wanted, minutes)
                expected.putAll(placed)
                lines =
                    placed.map { (id, start) ->
                        Triple(id, start, lines.firstOrNull { it.first == id }?.third ?: minutes)
                    }
            }
            val placement = Timeline.place(data, date, requested)
            assertEquals(incoming.map { it.itemId }, placement.created.map { it.itemId }, "seed $n")
            board.write(placement.shifted)
            board.write(placement.created)
            assertEquals(expected.toMap(), board.timed().associate { it.first to it.second }, "seed $n")
            board.assertNoOverlap("seed $n")
        }
    }

    @Test
    fun aLineThatWouldWrapPastTheDayEndKeepsItsOrderAndShowsPlusOneDay() {
        val day = LocalDate(2026, 12, 21)
        val data = planningData(listOf(task("a"), task("b")), listOf(line("a", day, at(23, 30), 60), line("b", day, at(23, 45), 15)))
        val changed = Timeline.setTimeFrame(data, day, "b", at(23, 45), 15)
        assertTrue(changed.isEmpty(), "same frame, nothing to do: $changed")
        val pushed = Timeline.resize(data, day, "a", 90)
        val b = pushed.single { it.itemId == "b" }
        assertEquals(at(1, 0), b.plannedStart)
        assertEquals(1, b.startDayOffset)
    }
}
