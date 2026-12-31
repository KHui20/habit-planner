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
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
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

/**
 * The rules of T-035 and T-036 written again from the criteria, for one daily item: what every day shows. [series] is
 * what a day without a line shows, [item] the newest values, [end] the last day of the repeat.
 */
private data class Model(
    val item: Values,
    val series: Map<LocalDate, Values>,
    val lines: Map<LocalDate, Line> = emptyMap(),
    val gone: Map<LocalDate, Gone> = emptyMap(),
    val end: LocalDate? = null,
) {
    fun inSeries(date: LocalDate) = end.let { it == null || date <= it }

    fun shown(date: LocalDate): Shown? {
        if (date in gone) return null
        val base = series.getValue(date)
        val line = lines[date] ?: return if (inSeries(date)) base.toShown(OccurrenceStatus.OPEN) else null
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
        val shown = requireNotNull(shown(date))
        return lines[date] ?: Line(shown.start, shown.minutes, shown.status)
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
                if (!reached(day) || day in gone) {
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
        copy(lines = lines + (date to lineFor(date)), gone = gone + (date to Gone(date !in lines, null)))

    fun removeFollowing(date: LocalDate): Model {
        var nextLines = lines
        var nextGone = gone
        // the day it was chosen on holds the record, with or without a line
        val onDay = gone[date]
        if (date !in nextLines) nextLines = nextLines + (date to lineFor(date))
        nextGone = nextGone + (date to Gone(if (onDay != null) onDay.virtual else date !in lines, date))
        lines.keys.filter { it > date && it !in gone }.forEach { nextGone = nextGone + (it to Gone(false, date)) }
        return copy(lines = nextLines, gone = nextGone, end = date.plus(-1, DateTimeUnit.DAY))
    }

    fun offered(date: LocalDate): Boolean {
        val mark = gone[date] ?: return false
        return mark.from == null || mark.from == date || mark.from !in gone
    }

    fun restore(date: LocalDate): Model {
        val mark = gone.getValue(date)
        val cut = mark.from == date && end == date.plus(-1, DateTimeUnit.DAY)
        val back = if (cut) gone.filterValues { it.from == date }.keys else setOf(date)
        val nextEnd = if (cut) null else end
        var nextLines = lines
        back.forEach {
            // a day that had no line has none again, if the repeat covers it
            if (gone.getValue(it).virtual && nextEnd.let { last -> last == null || it <= last }) nextLines = nextLines - it
        }
        return copy(lines = nextLines, gone = gone - back, end = nextEnd)
    }
}

/**
 * Tester (T-035, T-036): random ticks, scoped changes, deletes, Restores, Undos and Redos of one daily item, compared
 * after every step, day by day, with a model written from the criteria. A past or ticked day that changes when it
 * should not, or a deleted day that comes back, shows as a difference.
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
        return Model(values, (FIRST - 30..LAST + 30).associate { day(it) to values })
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
                Shown(it.item.title, it.item.notes, it.start, it.minutes, it.item.reminderMinutesBefore, it.item.targetMinutes, it.status)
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
            "after:\n${log.takeLast(12).joinToString("\n")}\n" +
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
        assertEquals(WINDOW.filter(model::offered).toSet(), offered, "Restore offered after:\n${log.takeLast(12).joinToString("\n")}")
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
        markOnce: Boolean,
    ): Model? {
        val date = day(random.nextInt(-8, 11))
        val shown = model.shown(date)
        return when (random.nextInt(10)) {
            0, 1 -> {
                shown ?: return null
                val status = OccurrenceStatus.entries.filter { it != OccurrenceStatus.MOVED && it != shown.status }.random(random)
                log += "status $date $status"
                planning.days.setStatus(id, date, status)
                model.status(date, status)
            }
            2, 3, 4, 5 -> {
                // the app asks only where the repeat reaches; a "whole series" change waits while days are cut off
                if (!model.inSeries(date)) return null
                val scope = SeriesScope.entries.random(random)
                if (scope == SeriesScope.THIS_ONE && shown == null) return null
                if (scope != SeriesScope.THIS_ONE && model.end != null) return null
                val change = random.value(n)
                log += "change $date $scope $change"
                assertTrue(planning.seriesEdits.change(id, date, scope, change), log.last())
                model.change(date, scope, change)
            }
            6 -> {
                shown ?: return null
                if (markOnce && date in everMarked) return null
                everMarked += date
                log += "delete this one $date"
                assertTrue(planning.series.removeOne(id, date), log.last())
                model.removeOne(date)
            }
            7 -> {
                if (model.end != null || !model.inSeries(date)) return null
                val marks = model.lines.keys.filter { it > date && it !in model.gone } + date
                if (markOnce && marks.any { it in everMarked }) return null
                everMarked += marks
                log += "delete this and following $date"
                assertTrue(planning.series.removeFollowing(id, date), log.last())
                model.removeFollowing(date)
            }
            else -> {
                val from = model.end?.plus(1, DateTimeUnit.DAY)?.takeIf { model.offered(it) && random.nextBoolean() }
                val target = from ?: WINDOW.filter(model::offered).randomOrNull(random) ?: return null
                // a "this one" day brought back after the repeat was cut off before it: tested on its own
                if (markOnce && !model.inSeries(target) && model.gone.getValue(target).from != target) return null
                log += "restore $target"
                assertTrue(planning.series.restore(id, target), log.last())
                model.restore(target)
            }
        }
    }

    /** With [markOnce] no day is deleted a second time (the case that failed in round 1, tested on its own). */
    private suspend fun walk(
        seed: Int,
        markOnce: Boolean,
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
                    val next = step(random, model, ++n, log, markOnce) ?: return@repeat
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

    @Test
    fun randomScopedChangesDeletesRestoresAndUndosNeverTouchADayTheyShouldNot() {
        for (seed in 1..SEEDS) {
            runBlocking { TesterSeriesModelTest().walk(seed, markOnce = true) }
        }
    }

    @Test
    fun theSameWithDaysDeletedAgainAfterARestoreOrAnUndo() {
        for (seed in 1..SEEDS) {
            runBlocking { TesterSeriesModelTest().walk(seed, markOnce = false) }
        }
    }

    private companion object {
        const val SEEDS = 40
        const val STEPS = 70
        const val HISTORY = 50
    }
}
