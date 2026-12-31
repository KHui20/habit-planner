@file:Suppress(
    "FunctionNaming",
    "MaxLineLength",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "TooManyFunctions",
    "NestedBlockDepth",
    "ReturnCount",
)

package com.kyle.planner.planning

import com.kyle.planner.data.ReplayResult
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.SeriesValues
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val THU = LocalDate(2026, 12, 24)

private fun day(offset: Int) = THU.plus(offset, DateTimeUnit.DAY)

private const val FIRST = -14
private const val LAST = 16
private val WINDOW = (FIRST..LAST).map(::day)

/** What one day of the series shows. */
private data class Shown(
    val title: String,
    val notes: String,
    val start: LocalTime?,
    val minutes: Int?,
    val reminder: Int?,
    val target: Int?,
    val status: OccurrenceStatus,
)

private data class Values(
    val title: String,
    val notes: String,
    val start: LocalTime?,
    val minutes: Int?,
    val reminder: Int?,
    val target: Int?,
)

/** [from] is set on a day taken by "this and following"; [virtual] means it had no line of its own. */
private data class Gone(
    val virtual: Boolean,
    val from: LocalDate?,
)

/** A day with a line of its own: its time, its status and what only it has. */
private data class Line(
    val start: LocalTime?,
    val minutes: Int?,
    val status: OccurrenceStatus,
    val title: String? = null,
    val notes: String? = null,
    val reminder: Pinned<Int>? = null,
    val target: Pinned<Int>? = null,
)

/** A move that "Undo move" can still take back: what the new day was before. */
private data class Move(
    val to: LocalDate,
    val was: OccurrenceStatus,
    val gone: Gone?,
    val line: Line?,
    /** The new day was deleted again since the move. */
    val deletedSince: Boolean = false,
)

private val TRACKED = (FIRST - 30..LAST + 30).map(::day)

/** A "Moved to" line is compared by its status only. */
private val MOVED_SHOWN = Shown("", "", null, null, null, null, OccurrenceStatus.MOVED)

/**
 * The rules of T-035 and T-036 written again from the criteria, for one daily item: what every day shows. [series] is
 * what a day of the repeat shows without anything of its own, [item] the newest values, [covered] the days the repeat
 * reaches, [taken] the days of the repeat that each "this and following" took.
 */
private data class Model(
    val item: Values,
    val series: Map<LocalDate, Values>,
    val lines: Map<LocalDate, Line> = emptyMap(),
    val gone: Map<LocalDate, Gone> = emptyMap(),
    val covered: Set<LocalDate> = TRACKED.filter { it >= day(FIRST) }.toSet(),
    val taken: Map<LocalDate, Set<LocalDate>> = emptyMap(),
    val moves: Map<LocalDate, Move> = emptyMap(),
) {
    val whole get() = TRACKED.all { it < day(FIRST) || it in covered }

    fun inSeries(date: LocalDate) = date in covered

    private fun base(date: LocalDate) = if (date in covered) series.getValue(date) else item

    fun shown(date: LocalDate): Shown? {
        if (date in gone) return null
        val base = base(date)
        val line = lines[date] ?: return if (inSeries(date)) base.toShown(OccurrenceStatus.OPEN) else null
        if (line.status == OccurrenceStatus.MOVED) return MOVED_SHOWN
        return Shown(
            line.title ?: base.title,
            line.notes ?: base.notes,
            line.start,
            line.minutes,
            if (line.reminder != null) line.reminder.value else base.reminder,
            if (line.target != null) line.target.value else base.target,
            line.status,
        )
    }

    private fun Values.toShown(status: OccurrenceStatus) = Shown(title, notes, start, minutes, reminder, target, status)

    private fun lineFor(date: LocalDate): Line {
        lines[date]?.let { return it }
        val base = base(date)
        return Line(base.start, base.minutes, OccurrenceStatus.OPEN)
    }

    fun status(
        date: LocalDate,
        status: OccurrenceStatus,
    ) = copy(lines = lines + (date to lineFor(date).copy(status = status)))

    fun change(
        date: LocalDate,
        scope: SeriesScope,
        change: SeriesValues,
    ): Model {
        fun Line.retimed() =
            copy(
                start = if (change.start != null) change.start!!.value else start,
                minutes = if (change.minutes != null) change.minutes!!.value else minutes,
            )

        if (scope == SeriesScope.THIS_ONE) {
            var line = lineFor(date).retimed()
            line =
                line.copy(
                    title = change.title ?: line.title,
                    notes = change.notes ?: line.notes,
                    reminder = change.reminder ?: line.reminder,
                    target = change.target ?: line.target,
                )
            return copy(lines = lines + (date to line))
        }

        fun Values.changed() =
            Values(
                change.title ?: title,
                change.notes ?: notes,
                if (change.start != null) change.start!!.value else start,
                if (change.minutes != null) change.minutes!!.value else minutes,
                if (change.reminder != null) change.reminder!!.value else reminder,
                if (change.target != null) change.target!!.value else target,
            )

        fun reached(day: LocalDate) = scope == SeriesScope.ALL || day >= date

        var next = lines
        val timed = change.start != null || change.minutes != null
        // the day the time was set on is placed as "Edit time" does, which gives it a line
        if (timed && date !in gone && shown(date)?.status?.let { it != OccurrenceStatus.DONE } == true) {
            next = next + (date to lineFor(date))
        }
        next =
            next.mapValues { (day, line) ->
                if (!reached(day) || day in gone || line.status == OccurrenceStatus.MOVED) {
                    line
                } else {
                    val cleared =
                        line.copy(
                            title = line.title.takeIf { change.title == null },
                            notes = line.notes.takeIf { change.notes == null },
                            reminder = line.reminder.takeIf { change.reminder == null },
                            target = line.target.takeIf { change.target == null },
                        )
                    if (line.status == OccurrenceStatus.DONE) cleared else cleared.retimed()
                }
            }
        val changedSeries = series.mapValues { (day, values) -> if (reached(day)) values.changed() else values }
        return copy(item = item.changed(), series = changedSeries, lines = next)
    }

    fun removeOne(date: LocalDate): Model =
        copy(
            lines = lines + (date to lineFor(date)),
            gone = gone + (date to Gone(date !in lines, null)),
            moves = touched(setOf(date)),
        )

    private fun touched(days: Set<LocalDate>) =
        moves.mapValues { (_, move) ->
            if (move.to in
                days
            ) {
                move.copy(deletedSince = true)
            } else {
                move
            }
        }

    /** The stored lines "this and following" from [date] takes, besides the day itself. */
    fun laterLines(date: LocalDate) =
        lines.filter { (day, line) -> day > date && day !in gone && line.status != OccurrenceStatus.MOVED }.keys

    fun removeFollowing(date: LocalDate): Model {
        val onDay = gone[date]
        val record = Gone(if (onDay != null) onDay.virtual else date !in lines, date)
        var nextGone = gone + (date to record)
        laterLines(date).forEach { nextGone = nextGone + (it to Gone(false, date)) }
        val cut = covered.filter { it >= date }.toSet()
        return copy(
            lines = lines + (date to lineFor(date)),
            gone = nextGone,
            covered = covered - cut,
            taken = taken + (date to cut),
            moves = touched(laterLines(date) + date),
        )
    }

    fun offered(date: LocalDate): Boolean {
        val mark = gone[date] ?: return false
        return mark.from == null || mark.from == date || mark.from !in gone
    }

    fun restore(date: LocalDate): Model {
        val mark = gone.getValue(date)
        val days = taken[date].orEmpty()
        // the repeat comes back with the record day of its delete, as long as nothing else repeats on those days
        // REPORTED (TesterSeriesDefectsTest): once the record day of an earlier "this and following" is no longer its
        // record (added to again, or deleted on its own), the repeat of a later one no longer comes back
        val before = date.minus(1, DateTimeUnit.DAY)
        val blocked =
            before !in covered && taken.any { (day, cut) -> day < date && gone[day]?.from != day && before in cut }
        val resumes =
            !blocked && mark.from == date && if (days.isEmpty()) covered.none { it >= date } else days.none { it in covered }
        val back = if (resumes) gone.filterValues { it.from == date }.keys else setOf(date)
        val nextCovered = if (resumes) covered + days else covered
        var nextLines = lines
        back.forEach {
            val line = nextLines.getValue(it)
            nextLines =
                when {
                    // a day that had no line has none again, if the repeat covers it
                    gone.getValue(it).virtual && it in nextCovered -> nextLines - it
                    it in nextCovered -> nextLines
                    // no repeat left over it: it keeps what it was called and so on itself
                    else -> {
                        val was = series.getValue(it)
                        val kept =
                            line.copy(
                                title = line.title ?: was.title,
                                notes = line.notes ?: was.notes,
                                reminder = line.reminder ?: Pinned(was.reminder),
                                target = line.target ?: Pinned(was.target),
                            )
                        nextLines + (it to kept)
                    }
                }
        }
        return copy(lines = nextLines, gone = gone - back, covered = nextCovered, taken = if (resumes) taken - date else taken)
    }

    /** "Add to day" of the item on a day it is not on. */
    fun add(date: LocalDate): Model {
        val base = base(date)
        return copy(lines = lines + (date to Line(base.start, base.minutes, OccurrenceStatus.OPEN)), gone = gone - date)
    }

    fun move(
        from: LocalDate,
        to: LocalDate,
    ): Model {
        val source = lineFor(from)
        val moved = source.copy(status = OccurrenceStatus.MOVED)
        val arrived = source.copy(status = OccurrenceStatus.OPEN)
        return copy(
            lines = lines + (from to moved) + (to to arrived),
            gone = gone - to,
            moves = moves + (from to Move(to, source.status, gone[to], lines[to])),
        )
    }

    fun canUndoMove(from: LocalDate): Boolean {
        val move = moves[from] ?: return false
        if (lines[from]?.status != OccurrenceStatus.MOVED || from in gone || move.to in gone) return false
        // deleted again in between, the old delete's record is not put back (reported, not tried here)
        if (move.gone != null && move.deletedSince) return false
        // moved past the end of a repeat that has since been restored: the new day turns "Skipped" (reported, not tried here)
        if (move.gone == null && move.line == null && move.to in covered) return false
        return shown(move.to).let { it == null || it.status == OccurrenceStatus.OPEN }
    }

    fun undoMove(from: LocalDate): Model {
        val move = moves.getValue(from)
        val line = move.line
        val nextLines = if (line == null) lines - move.to else lines + (move.to to line)
        val nextGone = move.gone?.let { gone + (move.to to it) } ?: (gone - move.to)
        return copy(
            lines = nextLines + (from to lines.getValue(from).copy(status = move.was)),
            gone = nextGone,
            moves = moves - from,
        )
    }
}

/**
 * Tester (T-035, T-036): random ticks, scoped changes, deletes, Restores, moves, Undos and Redos of one daily item,
 * compared after every step, day by day, with a model written from the criteria. A past or ticked day that changes
 * when it should not, or a deleted day that comes back, shows as a difference.
 */
class TesterSeriesModelTest {
    private val t = TestPlanner("d")
    private val planning = Planning(t.planner)
    private val store = PlanningStore(t.planner)
    private val writer = t.planner.writer
    private val id = "s"
    private val viewNow = Instant.fromEpochMilliseconds(TestPlanner.START_MS)

    /** Days a delete has ever marked, kept through Undo: see [walk]. */
    private val everMarked = mutableSetOf<LocalDate>()

    private fun initial(): Model {
        val values = Values("Series", "n0", LocalTime(9, 0), 30, 10, 20)
        return Model(values, TRACKED.associateWith { values })
    }

    private suspend fun setUp(): Model {
        t.planner.items.create(
            Item(
                id,
                ItemKind.TASK,
                "Series",
                notes = "n0",
                defaultStartTime = LocalTime(9, 0),
                defaultMinutes = 30,
                reminderMinutesBefore = 10,
                targetMinutes = 20,
                sortKey = "a",
            ),
        )
        t.planner.schedules.create(Schedule("sch", id, Recurrence.Daily, day(FIRST)))
        writer.history.clear()
        return initial()
    }

    private fun actual(): Map<LocalDate, Shown?> {
        val data = store.loadAll()
        return WINDOW.associateWith { date ->
            DayPlanner.plan(data, date, THU, viewNow).lines.singleOrNull()?.let {
                if (it.status == OccurrenceStatus.MOVED) {
                    MOVED_SHOWN
                } else {
                    Shown(
                        it.item.title,
                        it.item.notes,
                        it.start,
                        it.minutes,
                        it.item.reminderMinutesBefore,
                        it.item.targetMinutes,
                        it.status,
                    )
                }
            }
        }
    }

    private suspend fun check(
        model: Model,
        log: List<String>,
    ) {
        val expected = WINDOW.associateWith { model.shown(it) }
        val actual = actual()
        val wrong = WINDOW.filter { expected[it] != actual[it] }
        assertTrue(
            wrong.isEmpty(),
            "after:\n${log.takeLast(14).joinToString("\n")}\n" +
                wrong.take(4).joinToString("\n") { "$it expected ${expected[it]}\n$it actual   ${actual[it]}" },
        )
        val item = requireNotNull(t.planner.items.get(id))
        assertEquals(
            model.item,
            Values(item.title, item.notes, item.defaultStartTime, item.defaultMinutes, item.reminderMinutesBefore, item.targetMinutes),
            "the newest values of the series after:\n${log.takeLast(8).joinToString("\n")}",
        )
        val offered =
            store
                .loadDeleted(WINDOW.first(), WINDOW.last())
                .removed
                .map { it.date }
                .toSet()
        assertEquals(WINDOW.filter(model::offered).toSet(), offered, "Restore offered after:\n${log.takeLast(14).joinToString("\n")}")
    }

    private fun Random.value(n: Int): SeriesValues =
        when (nextInt(6)) {
            0 -> SeriesValues(title = "t$n")
            1 -> SeriesValues(notes = "notes$n")
            2 -> SeriesValues(start = Pinned(LocalTime(n / 60 % 24, n % 60)))
            3 -> SeriesValues(minutes = Pinned(31 + n))
            4 -> SeriesValues(reminder = Pinned(11 + n))
            else -> SeriesValues(target = Pinned(21 + n))
        }

    /** One random change both on the app and on the model; null if this pick has nothing to do. */
    private suspend fun step(
        random: Random,
        model: Model,
        n: Int,
        log: MutableList<String>,
        mode: Mode,
    ): Model? {
        val date = day(random.nextInt(-8, 11))
        val shown = model.shown(date)
        val markOnce = mode == Mode.MARK_ONCE
        return when (random.nextInt(if (mode == Mode.MOVES) 15 else 10)) {
            0, 1 -> {
                if (date in model.gone) {
                    // a tick on a deleted day is refused and changes nothing
                    log += "tick a deleted day $date"
                    assertFailsWith<IllegalStateException> { planning.days.setStatus(id, date, OccurrenceStatus.DONE) }
                    check(model, log)
                    return null
                }
                if (shown == null || shown.status == OccurrenceStatus.MOVED) return null
                val status = OccurrenceStatus.entries.filter { it != OccurrenceStatus.MOVED && it != shown.status }.random(random)
                log += "status $date $status"
                planning.days.setStatus(id, date, status)
                model.status(date, status)
            }
            2, 3, 4, 5 -> {
                // the app asks only where the repeat reaches; a "whole series" change waits while days are cut off
                if (!model.inSeries(date) || shown?.status == OccurrenceStatus.MOVED) return null
                val scope = SeriesScope.entries.random(random)
                if (scope == SeriesScope.THIS_ONE && shown == null) return null
                if (scope != SeriesScope.THIS_ONE && !model.whole) return null
                val change = random.value(n)
                log += "change $date $scope $change"
                assertTrue(planning.seriesEdits.change(id, date, scope, change), log.last())
                model.change(date, scope, change)
            }
            6 -> {
                if (shown == null || shown.status == OccurrenceStatus.MOVED) return null
                if (markOnce && date in everMarked) return null
                everMarked += date
                log += "delete this one $date"
                assertTrue(planning.series.removeOne(id, date), log.last())
                model.removeOne(date)
            }
            7 -> {
                if (model.lines[date]?.status == OccurrenceStatus.MOVED) return null
                if (!model.inSeries(date) && shown == null) return null
                val marks = model.laterLines(date) + date
                if (markOnce && marks.any { it in everMarked }) return null
                everMarked += marks
                log += "delete this and following $date"
                assertTrue(planning.series.removeFollowing(id, date), log.last())
                model.removeFollowing(date)
            }
            8, 9 -> {
                val target = WINDOW.filter(model::offered).randomOrNull(random) ?: return null
                // a "this one" day brought back after the repeat was cut off before it: tested on its own
                if (markOnce && !model.inSeries(target) && model.gone.getValue(target).from != target) return null
                log += "restore $target"
                assertTrue(planning.series.restore(id, target), log.last())
                model.restore(target)
            }
            10, 11 -> {
                // "Move to date…" onto a deleted day, or onto one the repeat no longer reaches
                // (a skipped line that is moved comes back open from "Undo move", as in 0.2.1: not tried here)
                if (shown == null || shown.status == OccurrenceStatus.MOVED || shown.status == OccurrenceStatus.SKIPPED) return null
                val used =
                    model.moves
                        .filterKeys { model.lines[it]?.status == OccurrenceStatus.MOVED }
                        .values
                        .map { it.to }
                val free = (-8..10).map(::day).filter { model.shown(it) == null && it !in used }
                val to = free.randomOrNull(random) ?: return null
                log += "move $date to $to (gone ${model.gone[to]})"
                val result = planning.days.moveToDate(id, date, to)
                assertTrue(result is MoveResult.Moved, "${log.last()}: $result")
                model.move(date, to)
            }
            12, 13 -> {
                val from =
                    model.moves.keys
                        .filter(model::canUndoMove)
                        .randomOrNull(random) ?: return null
                log += "undo move $from (to ${model.moves[from]})"
                assertTrue(planning.days.undoMove(id, from), log.last())
                model.undoMove(from)
            }
            else -> {
                if (shown != null) return null
                log += "add to day $date"
                assertNotNull(planning.backlog.addToDay(id, date), log.last())
                model.add(date)
            }
        }
    }

    private enum class Mode {
        /** No day is deleted a second time. */
        MARK_ONCE,

        /** Days deleted again after a Restore or an Undo, restored in any order. */
        ANY_ORDER,

        /** Also moves onto deleted days, "Undo move" and "Add to day". */
        MOVES,
    }

    private suspend fun walk(
        seed: Int,
        mode: Mode,
    ) {
        val random = Random(seed)
        var model = setUp()
        val undo = ArrayDeque<Model>()
        val redo = ArrayDeque<Model>()
        val log = mutableListOf("seed $seed")
        var n = 0
        repeat(STEPS) {
            t.clock.nowMs += 1_000
            when (random.nextInt(8)) {
                0 ->
                    if (undo.isNotEmpty()) {
                        log += "undo"
                        assertEquals(ReplayResult.DONE, writer.undo(), log.joinToString("\n"))
                        redo.addLast(model)
                        model = undo.removeLast()
                        check(model, log)
                    }
                1 ->
                    if (redo.isNotEmpty()) {
                        log += "redo"
                        assertEquals(ReplayResult.DONE, writer.redo(), log.joinToString("\n"))
                        undo.addLast(model)
                        model = redo.removeLast()
                        check(model, log)
                    }
                else -> {
                    val next = step(random, model, ++n, log, mode) ?: return@repeat
                    undo.addLast(model)
                    if (undo.size > HISTORY) undo.removeFirst()
                    redo.clear()
                    model = next
                    check(model, log)
                }
            }
        }
        // and all the way back
        while (undo.isNotEmpty()) {
            log += "undo"
            assertEquals(ReplayResult.DONE, writer.undo(), log.joinToString("\n"))
            model = undo.removeLast()
            check(model, log)
        }
    }

    private fun walks(mode: Mode) {
        val failed =
            (1..SEEDS).mapNotNull { seed ->
                runCatching { runBlocking { TesterSeriesModelTest().walk(seed, mode) } }.exceptionOrNull()?.let { seed to it }
            }
        assertTrue(failed.isEmpty(), "seeds ${failed.map { it.first }}; first:\n${failed.firstOrNull()?.second?.message}")
    }

    @Test
    fun randomScopedChangesDeletesRestoresAndUndosNeverTouchADayTheyShouldNot() = walks(Mode.MARK_ONCE)

    @Test
    fun theSameWithDaysDeletedAgainAfterARestoreOrAnUndo() = walks(Mode.ANY_ORDER)

    @Test
    fun theSameWithMovesOntoDeletedDaysUndoMoveAndAddToDay() = walks(Mode.MOVES)

    private companion object {
        const val SEEDS = 300
        const val STEPS = 70
        const val HISTORY = 50
    }
}
